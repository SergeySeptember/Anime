package local.animesources

/** MAIN without an explicit destination should resume the task, never replace its current page. */
internal fun duplicateLauncherStart(taskRoot: Boolean, action: String?, launcherCategory: Boolean, destination: Boolean) =
    !taskRoot && action == "android.intent.action.MAIN" && launcherCategory && !destination
