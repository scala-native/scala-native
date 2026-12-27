package scala.scalanative.runtime.io

/** The process-wide [[IOPoller]], on the best queue of the platform. */
private[scalanative] object BuiltinIOPoller
    extends QueuePoller(() => EventQueue.open())
