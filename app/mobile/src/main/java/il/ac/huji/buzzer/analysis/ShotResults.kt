package il.ac.huji.buzzer.analysis

import java.io.BufferedReader

/** One row of shots.csv, as written by analysis/shots_from_session.py on the laptop. */
data class ShotResult(
    val shot: Int,
    /** Time of the release on the phone clock. */
    val releaseMs: Double,
    val releaseHeightM: Double?,
    val apexHeightM: Double?,
    val releaseAngleDeg: Double?,
    /** Null if the analysis could not tell. */
    val made: Boolean?,
    val snapDps: Double?,
)

object ShotsCsv {
    const val MARKER_COLUMN = "release_height_m"

    fun read(reader: BufferedReader): List<ShotResult> {
        val table = CsvTable(reader.readLine() ?: "")
        val shot = table.column("shot")
        val release = table.column("release_t_ms")
        val height = table.column(MARKER_COLUMN)
        val apex = table.column("apex_height_m")
        val angle = table.column("release_angle_deg")
        val made = table.column("made")
        val snap = table.column("gyro_peak_dps")
        return reader.readLines().mapNotNull { line ->
            val row = line.split(',')
            val n = row.number(shot)
            val t = row.number(release)
            if (n == null || t == null) return@mapNotNull null
            ShotResult(
                shot = n.toInt(),
                releaseMs = t,
                releaseHeightM = row.number(height),
                apexHeightM = row.number(apex),
                releaseAngleDeg = row.number(angle),
                made = row.number(made)?.let { it >= 0.5 },
                snapDps = row.number(snap),
            )
        }
    }
}

/** The player's own made shots, the reference for every shot. Never an ideal shot. */
data class MadeAverage(
    val shots: Int,
    val releaseHeightM: Double?,
    val releaseAngleDeg: Double?,
    val snapDps: Double?,
) {
    /** With fewer made shots than this, the comparison says more about chance than about technique. */
    val enough: Boolean get() = shots >= MIN_SHOTS

    companion object {
        /** A guess, to be replaced when there are real sessions. */
        const val MIN_SHOTS = 5

        /** The average of the made shots in [all], without [except], so a shot is not compared with itself. */
        fun of(all: List<ShotResult>, except: ShotResult? = null): MadeAverage? {
            val made = all.filter { it.made == true && it.shot != except?.shot }
            if (made.isEmpty()) return null
            return MadeAverage(
                shots = made.size,
                releaseHeightM = made.mapNotNull { it.releaseHeightM }.averageOrNull(),
                releaseAngleDeg = made.mapNotNull { it.releaseAngleDeg }.averageOrNull(),
                snapDps = made.mapNotNull { it.snapDps }.averageOrNull(),
            )
        }
    }
}

internal fun List<Double>.averageOrNull(): Double? = if (isEmpty()) null else average()
