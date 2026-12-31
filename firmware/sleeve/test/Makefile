FLAGS = -std=gnu17 -O1 -g -Wall -Wextra -fsanitize=address,undefined -I../main -Istubs
LOGIC = ../main/packet.c ../main/commands.c ../main/timestamp.c ../main/fifo_slots.c ../main/status.c
ST = ../components/lsm6dsv16x

test: build/logic build/imu1 build/imu3 build/vibration
	./build/logic
	./build/imu1
	./build/imu3
	./build/vibration

build/logic: test_logic.c $(LOGIC) $(wildcard ../main/*.h)
	mkdir -p build
	$(CC) $(FLAGS) -Werror -o $@ test_logic.c $(LOGIC) -lm

IMU = test_imu.c ../main/imu.c $(LOGIC) $(ST)/lsm6dsv16x_reg.c
QUIET = -Wno-unused-parameter -Wno-sign-compare

build/imu1: $(IMU) $(wildcard ../main/*.h stubs/*.h)
	mkdir -p build
	$(CC) $(FLAGS) $(QUIET) -Istubs -I$(ST) -o $@ $(IMU) -lm

build/imu3: $(IMU) $(wildcard ../main/*.h stubs/*.h)
	mkdir -p build
	$(CC) $(FLAGS) $(QUIET) -DCONFIG_BUZZER_FULL_SLEEVE -Istubs -I$(ST) -o $@ $(IMU) -lm

build/vibration: test_vibration.c ../main/vibration.c $(wildcard ../main/*.h stubs/*.h)
	mkdir -p build
	$(CC) $(FLAGS) -Werror -DCONFIG_BUZZER_FULL_SLEEVE -Istubs -o $@ test_vibration.c ../main/vibration.c

.PHONY: test
