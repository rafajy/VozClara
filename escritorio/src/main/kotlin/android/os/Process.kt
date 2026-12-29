package android.os

/** Sustituto de escritorio de android.os.Process: en el PC no se cambia la prioridad del hilo (lo decide el sistema). */
object Process {
    const val THREAD_PRIORITY_DEFAULT = 0
    const val THREAD_PRIORITY_BACKGROUND = 10
    const val THREAD_PRIORITY_DISPLAY = -4
    const val THREAD_PRIORITY_AUDIO = -16
    const val THREAD_PRIORITY_URGENT_AUDIO = -19
    const val THREAD_PRIORITY_FOREGROUND = -2
    const val THREAD_PRIORITY_MORE_FAVORABLE = -1
    @JvmStatic fun myTid(): Int = 0
    @JvmStatic fun myPid(): Int = ProcessHandle.current().pid().toInt()
    @JvmStatic fun getThreadPriority(tid: Int): Int = THREAD_PRIORITY_DEFAULT
    @JvmStatic fun setThreadPriority(prioridad: Int) {}
}
