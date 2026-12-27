package android.os

/** In place of Android's in the host tests: the core reads the version, which is null there. */
class Build {
    object VERSION {
        const val RELEASE = "test"
        const val SDK_INT = 0
    }
}
