package il.ac.huji.buzzer.ui

import il.ac.huji.buzzer.analysis.SessionDetails

/**
 * Which screens show the sample session, and the words they use.
 * A real recording is never treated as sample data, even if a file is missing.
 */
object SampleData {
    const val BADGE = "Sample data"
    const val SESSION_BANNER =
        "These three shots are made up, to show what the analysis looks like. They are not a real result."
    const val SHOT_BANNER = "This shot is made up, not a real measurement."
    const val FAKE_SLEEVE_BANNER =
        "This phone plays the sleeve. All the data it sends is made up: a still hand with a wrist snap every 4 seconds."
    const val HOME_TITLE = "See a sample analysis"
    const val HOME_TEXT = "Three made-up shots, to show what you get"
    const val LIST_TITLE = "Sample session"
    const val LIST_TEXT = "Three made-up shots, to show what you get"

    /** True only for the built-in sample session name. Folder names of real recordings never match. */
    fun isSampleSession(name: String): Boolean = name == SessionDetails.SAMPLE

    /**
     * The badge is shown only when the loaded details say the session is the sample
     * and the name is the sample name. A real session stays unmarked.
     */
    fun showBadge(sessionName: String, detailsAreSample: Boolean): Boolean =
        detailsAreSample && isSampleSession(sessionName)
}
