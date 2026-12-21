import java.lang.reflect.{Array => JArray}

import scala.scalanative.reflect.OutOfRuntimeClassSpaceError

// No code names arrays of these classes
class ProbeA
class ProbeB

class Known

object Main {
  def check(cond: Boolean, msg: => String): Unit =
    if (!cond) throw new AssertionError(msg)

  def main(args: Array[String]): Unit = {
    val created = new java.util.ArrayList[Class[_]]
    var error: OutOfRuntimeClassSpaceError = null
    var failedOn: Class[_] = null
    for (probe <- List[Class[_]](classOf[ProbeA], classOf[ProbeB])) {
      var cls: Class[_] = probe
      try {
        while (error == null && created.size() < 1000) {
          cls = JArray.newInstance(cls, 0).getClass
          created.add(cls)
        }
      } catch {
        case e: OutOfRuntimeClassSpaceError => error = e; failedOn = cls
        case _: IllegalArgumentException    => () // 255 dimensions, next probe
      }
    }
    check(error != null, s"pool not exhausted after ${created.size()} classes")
    // 4 KiB at least, about 200 bytes per class
    check(created.size() >= 16, s"only ${created.size()} classes fit")

    val lines = error.getMessage().linesIterator.toList
    val listed = lines.filter(_.startsWith("  ")).map(_.trim)
    check(
      listed.toSet == created.toArray
        .map(_.asInstanceOf[Class[_]].getName)
        .toSet,
      s"listed types differ from the created ones:\n${error.getMessage()}"
    )
    check(listed == listed.sorted, "listed types are not sorted")
    check(lines.head.contains(failedOn.getName), lines.head)

    // Classes created before the pool was full keep working
    val last = created.get(created.size() - 1)
    check(
      JArray.newInstance(last.getComponentType, 1).getClass eq last,
      "cache"
    )
    System.gc()
    check(
      last.getName.endsWith("LProbeA;") || last.getName.endsWith("LProbeB;"),
      last.getName
    )

    // Classes defined by the linker need no pool
    check(new Array[Known](1).getClass.getName == "[LKnown;", "linker class")
    check(
      JArray.newInstance(classOf[Known], 1).getClass eq classOf[Array[Known]],
      "linker class from newInstance"
    )
    println(s"pool held ${created.size()} runtime array classes")
  }
}
