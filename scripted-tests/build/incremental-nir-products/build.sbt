ThisBuild / scalaVersion := sys.props("scala.version")

lazy val lib = project.enablePlugins(ScalaNativePlugin)
lazy val app = project
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(lib)
  .settings(
    checkGenerated := {
      val classes = (Compile / classDirectory).value
      val files = (classes / "shared" ** "Greeting*.nir").get()
      // Lambdas no longer produce dedicated NIR files, see nir.Op.Lambda
      assert(files.exists(_.getName.contains("ReflectivelyInstantiate")))
      if (scalaVersion.value.startsWith("3.")) {
        assert(files.exists(_.getName == "GreetingWithLazyVal$.nir"), files)
        assert(!(classes / "shared" / "GreetingWithLazyVal$.class").exists())
      }
    },
    checkRecompiled := {
      val classes = (Compile / classDirectory).value
      val names =
        (classes / "shared" ** "Greeting*.nir").get().map(_.getName).toSet
      assert(names == Set("Greeting.nir", "Greeting$.nir"), names)
    },
    checkRemoved := {
      val classes = (Compile / classDirectory).value
      assert((classes / "shared" ** "Greeting*.nir").get().isEmpty)
    }
  )

// The compiler plugin renames java.lang._Cloneable, but not the class of the
// same name in another package
lazy val renamed = project
  .enablePlugins(ScalaNativePlugin)
  .settings(
    checkGenerated := {
      val names = nirFiles((Compile / classDirectory).value)
      val expected = Set(
        "java/lang/Cloneable.nir",
        "java/lang/NullPointerException.nir",
        "example/java/lang/_Cloneable.nir",
        "example/java/lang/Cloneable.nir"
      )
      // Named after the JVM class
      val (generated, classes) =
        names.partition(_.contains("ReflectivelyInstantiate"))
      assert(generated.nonEmpty)
      assert(generated.forall(_.contains("_NullPointerException")), generated)
      assert(classes == expected, classes)
    },
    checkRemoved := {
      val names = nirFiles((Compile / classDirectory).value)
      assert(names == Set("example/java/lang/Cloneable.nir"), names)
    }
  )

def nirFiles(classes: File): Set[String] =
  (classes ** "*.nir")
    .get()
    .map(file =>
      classes.toPath.relativize(file.toPath).toString.replace('\\', '/')
    )
    .toSet

lazy val checkGenerated =
  taskKey[Unit]("Check Native-only products are generated")
lazy val checkRecompiled =
  taskKey[Unit]("Check stale products of a changed source")
lazy val checkRemoved = taskKey[Unit]("Check deleted source NIR products")
