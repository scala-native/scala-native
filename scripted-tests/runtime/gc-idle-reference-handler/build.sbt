enablePlugins(ScalaNativePlugin)

scalaVersion := {
  val version = System.getProperty("scala.version")
  if (version == null)
    sys.error("Specify -Dscala.version in scriptedLaunchOpts")
  else version
}

// Unoptimized code leaves the most pointers on the stack
nativeConfig ~= (_.withMode(scala.scalanative.build.Mode.debug)
  .withMultithreading(true))
