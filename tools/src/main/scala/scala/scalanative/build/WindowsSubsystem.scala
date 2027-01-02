package scala.scalanative
package build

/** Subsystem of a Windows executable, selecting whether the program needs a
 *  console. Ignored when not targeting Windows.
 *
 *  @param name
 *    the name of the [[WindowsSubsystem]]
 */
sealed abstract class WindowsSubsystem private (val name: String) {
  override def toString: String = name
}

object WindowsSubsystem {

  private[scalanative] case object Console extends WindowsSubsystem("console")

  private[scalanative] case object Windows extends WindowsSubsystem("windows")

  /** Console application, a console is attached or created at startup. */
  def console: WindowsSubsystem = Console

  /** GUI application started without a console. The program still starts in
   *  `main`, standard streams are only usable when redirected by the parent
   *  process.
   */
  def windows: WindowsSubsystem = Windows

  /** Default subsystem, [[#console]]. */
  def default: WindowsSubsystem = Console

  def apply(name: String): WindowsSubsystem = name.toLowerCase match {
    case "console" => Console
    case "windows" => Windows
    case value     =>
      throw new IllegalArgumentException(
        s"Unknown Windows subsystem: '$value'"
      )
  }
}
