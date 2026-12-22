package com.onesixrom.innoextract

/** Thin wrapper around the innoextract JNI library (app/src/main/cpp/innoextract_jni.cpp). */
object NativeLib {

    /** Receives innoextract's output. Called on the thread that called [run]. */
    interface Callback {
        /** One line of output; [isError] is true for stderr (warnings / errors). */
        fun onLine(line: String, isError: Boolean)

        /** [value] in 0..1, or negative when the total is unknown. [label] is e.g. "12.3 MiB/s". */
        fun onProgress(value: Float, label: String)
    }

    enum class Mode(val id: Int) { EXTRACT(0), LIST(1), TEST(2), INFO(3) }

    const val EXIT_SUCCESS = 0
    const val EXIT_USER_ERROR = 1
    const val EXIT_DATA_ERROR = 2
    const val EXIT_CANCELLED = 3

    init {
        System.loadLibrary("innoextract")
    }

    @JvmStatic
    external fun version(): String

    /** Generated from upstream's VERSION and LICENSE files (see innoextract_jni.cpp). */
    class ReleaseInfo(
        val name: String,
        val version: String,
        val innoSetupVersions: String,
        val copyright: String,
        val license: String,
        val bugTracker: String,
    )

    fun releaseInfo(): ReleaseInfo = releaseInfoNative().let { ReleaseInfo(it[0], it[1], it[2], it[3], it[4], it[5]) }

    @JvmStatic
    private external fun releaseInfoNative(): Array<String>

    /** Requests the running [run] call to stop at the next progress update. */
    @JvmStatic
    external fun cancel()

    /**
     * Runs innoextract on [installer] (blocking - call from a worker thread).
     * Only one run may be active at a time.
     */
    @JvmStatic
    external fun run(
        installer: String,
        outputDir: String,
        mode: Int,
        lowercase: Boolean,
        language: String?,
        password: String?,
        gog: Boolean,
        callback: Callback,
    ): Int
}
