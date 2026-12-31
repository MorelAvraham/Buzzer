#include "ble_stream.h"

#include <assert.h>
#include <string.h>

#include "esp_log.h"
#include "esp_timer.h"
#include "host/ble_hs.h"
#include "host/util/util.h"
#include "nimble/nimble_port.h"
#include "nimble/nimble_port_freertos.h"
#include "services/gap/ble_svc_gap.h"
#include "services/gatt/ble_svc_gatt.h"

#include "commands.h"
#include "imu.h"
#include "vibration.h"

static const char *TAG = "ble";

// a0e8000X-f9e8-48f1-abb4-2eccab5b865a, last byte first.
#define BUZZER_UUID(x) \
    BLE_UUID128_INIT(0x5a, 0x86, 0x5b, 0xab, 0xcc, 0x2e, 0xb4, 0xab, 0xf1, 0x48, 0xe8, 0xf9, (x), 0x00, 0xe8, 0xa0)
static const ble_uuid128_t service_uuid = BUZZER_UUID(0x01);
static const ble_uuid128_t data_uuid = BUZZER_UUID(0x02);
static const ble_uuid128_t control_uuid = BUZZER_UUID(0x03);
static const ble_uuid128_t status_uuid = BUZZER_UUID(0x04);

static uint16_t data_handle, status_handle;
static uint8_t own_address_type;
static volatile uint16_t connection = BLE_HS_CONN_HANDLE_NONE;
static volatile int wanted_rate;
static volatile bool data_on, status_on;
static uint8_t last_reply[PING_REPLY_BYTES];

static void advertise(void);

bool ble_stream_connected(void) { return connection != BLE_HS_CONN_HANDLE_NONE; }
int ble_stream_wanted_rate(void) { return ble_stream_connected() && data_on ? wanted_rate : 0; }

int ble_stream_mtu(void)
{
    uint16_t c = connection;
    int mtu = c == BLE_HS_CONN_HANDLE_NONE ? 0 : ble_att_mtu(c);
    return mtu == 0 ? BLE_ATT_MTU_DFLT : mtu;
}

static bool notify(uint16_t handle, const void *data, size_t size)
{
    uint16_t c = connection;
    if (c == BLE_HS_CONN_HANDLE_NONE) return false;
    struct os_mbuf *om = ble_hs_mbuf_from_flat(data, size);
    if (om == NULL) return false;
    return ble_gatts_notify_custom(c, handle, om) == 0; // frees om in every case
}

bool ble_stream_send(const uint8_t *packet, size_t size) { return notify(data_handle, packet, size); }

bool ble_stream_send_status(const uint8_t *report, size_t size)
{
    return status_on && notify(status_handle, report, size);
}

static int on_control(struct ble_gatt_access_ctxt *ctxt, int64_t now_us)
{
    uint8_t data[8];
    uint16_t size = 0;
    if (ble_hs_mbuf_to_flat(ctxt->om, data, sizeof data, &size) != 0) return BLE_ATT_ERR_INVALID_ATTR_VALUE_LEN;
    command_t c = command_parse(data, size);
    switch (c.type) {
    case CMD_START:
        if (!imu_rate_ok(c.rate_hz)) {
            ESP_LOGW(TAG, "the phone asked for %u samples per second, which the sensor does not have", c.rate_hz);
            return BLE_ATT_ERR_UNLIKELY;
        }
        ESP_LOGI(TAG, "start, %u samples per second", c.rate_hz);
        wanted_rate = c.rate_hz;
        return 0;
    case CMD_STOP:
        ESP_LOGI(TAG, "stop");
        wanted_rate = 0;
        return 0;
    case CMD_VIBRATE:
        vibration_run(c.point, c.duration_ms, c.strength);
        return 0;
    case CMD_PING:
        command_ping_reply(last_reply, c.phone_ms, (uint32_t)now_us);
        notify(status_handle, last_reply, sizeof last_reply);
        return 0;
    default:
        ESP_LOGW(TAG, "a command of %u bytes that is not in the format", size);
        return BLE_ATT_ERR_UNLIKELY;
    }
}

static int on_access(uint16_t conn, uint16_t handle, struct ble_gatt_access_ctxt *ctxt, void *arg)
{
    // First of all, so the ping reply says when the request was read.
    int64_t now_us = esp_timer_get_time();
    if (ctxt->op == BLE_GATT_ACCESS_OP_WRITE_CHR) return on_control(ctxt, now_us);
    if (ctxt->op == BLE_GATT_ACCESS_OP_READ_CHR) {
        // Status holds the last ping reply, and only zeros before the first ping.
        return os_mbuf_append(ctxt->om, last_reply, sizeof last_reply) == 0 ? 0 : BLE_ATT_ERR_INSUFFICIENT_RES;
    }
    return BLE_ATT_ERR_UNLIKELY;
}

static const struct ble_gatt_svc_def services[] = {
    {
        .type = BLE_GATT_SVC_TYPE_PRIMARY,
        .uuid = &service_uuid.u,
        .characteristics = (struct ble_gatt_chr_def[]) {
            { .uuid = &data_uuid.u, .access_cb = on_access, .flags = BLE_GATT_CHR_F_NOTIFY, .val_handle = &data_handle },
            { .uuid = &control_uuid.u, .access_cb = on_access, .flags = BLE_GATT_CHR_F_WRITE },
            { .uuid = &status_uuid.u, .access_cb = on_access, .flags = BLE_GATT_CHR_F_READ | BLE_GATT_CHR_F_NOTIFY,
              .val_handle = &status_handle },
            { 0 },
        },
    },
    { 0 },
};

static int on_gap(struct ble_gap_event *event, void *arg)
{
    switch (event->type) {
    case BLE_GAP_EVENT_CONNECT:
        if (event->connect.status != 0) {
            advertise();
            return 0;
        }
        wanted_rate = 0;
        data_on = status_on = false;
        connection = event->connect.conn_handle;
        ESP_LOGI(TAG, "a phone connected");
        // Longer packets on the air, so one notification is one packet.
        ble_gap_set_data_len(connection, 251, 2120);
        // 15 to 30 ms, no slave latency, 4 s supervision. Short enough for 240 Hz, long enough
        // that a missed event does not drop the link. The phone may refuse; the link still works.
        struct ble_gap_upd_params conn = {
            .itvl_min = 12,
            .itvl_max = 24,
            .latency = 0,
            .supervision_timeout = 400,
        };
        ble_gap_update_params(connection, &conn);
        return 0;
    case BLE_GAP_EVENT_DISCONNECT:
        ESP_LOGI(TAG, "the phone disconnected, reason 0x%x", event->disconnect.reason);
        connection = BLE_HS_CONN_HANDLE_NONE;
        vibration_stop_all();
        wanted_rate = 0;
        data_on = status_on = false;
        advertise();
        return 0;
    case BLE_GAP_EVENT_SUBSCRIBE:
        if (event->subscribe.attr_handle == data_handle) data_on = event->subscribe.cur_notify;
        if (event->subscribe.attr_handle == status_handle) status_on = event->subscribe.cur_notify;
        return 0;
    case BLE_GAP_EVENT_MTU:
        ESP_LOGI(TAG, "MTU %u", event->mtu.value);
        return 0;
    case BLE_GAP_EVENT_ADV_COMPLETE:
        advertise();
        return 0;
    default:
        return 0;
    }
}

static void advertise(void)
{
    // The app looks for the service, so the service is in the advertisement. The name is in the scan response.
    struct ble_hs_adv_fields fields = {
        .flags = BLE_HS_ADV_F_DISC_GEN | BLE_HS_ADV_F_BREDR_UNSUP,
        .uuids128 = &service_uuid,
        .num_uuids128 = 1,
        .uuids128_is_complete = 1,
    };
    const char *name = ble_svc_gap_device_name();
    struct ble_hs_adv_fields response = {
        .name = (const uint8_t *)name,
        .name_len = strlen(name),
        .name_is_complete = 1,
    };
    struct ble_gap_adv_params params = {
        .conn_mode = BLE_GAP_CONN_MODE_UND,
        .disc_mode = BLE_GAP_DISC_MODE_GEN,
        .itvl_min = BLE_GAP_ADV_ITVL_MS(100),
        .itvl_max = BLE_GAP_ADV_ITVL_MS(150),
    };
    int err = ble_gap_adv_set_fields(&fields);
    if (err == 0) err = ble_gap_adv_rsp_set_fields(&response);
    if (err == 0) err = ble_gap_adv_start(own_address_type, NULL, BLE_HS_FOREVER, &params, on_gap, NULL);
    if (err != 0 && err != BLE_HS_EALREADY) ESP_LOGE(TAG, "advertising did not start, error %d", err);
    else ESP_LOGI(TAG, "waiting for a phone as \"%s\"", name);
}

static void on_sync(void)
{
    if (ble_hs_util_ensure_addr(0) != 0 || ble_hs_id_infer_auto(0, &own_address_type) != 0) {
        ESP_LOGE(TAG, "no Bluetooth address");
        return;
    }
    advertise();
}

static void on_reset(int reason) { ESP_LOGE(TAG, "Bluetooth started again, reason %d", reason); }

static void host_task(void *arg)
{
    nimble_port_run();
    nimble_port_freertos_deinit();
}

void ble_stream_start(void)
{
    ESP_ERROR_CHECK(nimble_port_init());
    ble_hs_cfg.sync_cb = on_sync;
    ble_hs_cfg.reset_cb = on_reset;
    ble_svc_gap_init();
    ble_svc_gatt_init();
    int err = ble_gatts_count_cfg(services);
    if (err == 0) err = ble_gatts_add_svcs(services);
    if (err == 0) err = ble_svc_gap_device_name_set("Buzzer sleeve");
    assert(err == 0);
    nimble_port_freertos_init(host_task);
}
