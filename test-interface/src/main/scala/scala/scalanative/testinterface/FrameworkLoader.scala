package scala.scalanative.testinterface

import sbt.testing.Framework

import scala.scalanative.reflect.{InstantiatableClass, Reflect}

private[testinterface] object FrameworkLoader {
  def isFramework(clazz: InstantiatableClass): Boolean =
    classOf[Framework].isAssignableFrom(clazz.runtimeClass)

  def loadFramework(frameworkName: String): Framework = {
    Reflect
      .lookupInstantiatableClass(frameworkName)
      .getOrElse(throw new InstantiationError(frameworkName))
      .newInstance()
      .asInstanceOf[Framework]
  }

  def detectFrameworkNames(names: List[List[String]]): List[Option[String]] = {
    def frameworkExists(name: String): Boolean =
      Reflect.lookupInstantiatableClass(name).exists(isFramework)

    for (frameworkNames <- names)
      yield frameworkNames.find(frameworkExists)
  }

  def tryLoadFramework(names: List[String]): Option[Framework] = {
    def tryLoad(name: String): Option[Framework] = {
      Reflect.lookupInstantiatableClass(name).collect {
        case clazz if isFramework(clazz) =>
          clazz.newInstance().asInstanceOf[Framework]
      }
    }

    names.iterator.map(tryLoad).collectFirst {
      case Some(framework) => framework
    }
  }

}
