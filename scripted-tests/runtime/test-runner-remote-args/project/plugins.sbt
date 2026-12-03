// sbt 2: do not cache this build's tasks, checks must rerun
Compile / scalacOptions += "-Xmacro-settings:sbt:no-default-task-cache"
