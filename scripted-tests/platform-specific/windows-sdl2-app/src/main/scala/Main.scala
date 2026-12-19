import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

@extern
object SDL {
  type SDL_version = CStruct3[UByte, UByte, UByte]

  def SDL_SetMainReady(): Unit = extern
  def SDL_Init(flags: UInt): CInt = extern
  def SDL_Quit(): Unit = extern
  def SDL_GetError(): CString = extern
  def SDL_GetVersion(version: Ptr[SDL_version]): Unit = extern
  def SDL_RegisterEvents(count: CInt): UInt = extern
  def SDL_PushEvent(event: Ptr[Byte]): CInt = extern
  def SDL_PollEvent(event: Ptr[Byte]): CInt = extern
}

// Entered through the generated main, SDL2main is not needed
object Main {
  import SDL._

  final val SDL_INIT_EVENTS = 0x4000
  final val SDL_EventSize = 56

  def main(args: Array[String]): Unit = Zone.acquire { implicit z =>
    println("args: " + args.mkString("|"))
    println("gui: " + LinktimeInfo.isWindowsGuiApplication)

    SDL_SetMainReady()
    if (SDL_Init(SDL_INIT_EVENTS.toUInt) != 0)
      throw new RuntimeException("SDL_Init: " + fromCString(SDL_GetError()))
    try {
      val version = alloc[SDL_version]()
      SDL_GetVersion(version)
      println(s"SDL ${version._1}.${version._2}.${version._3}")

      // SDL_UserEvent: Uint32 type, Uint32 timestamp, Uint32 windowID, Sint32 code
      val userEvent = SDL_RegisterEvents(1)
      val sent = alloc[Byte](SDL_EventSize)
      !sent.asInstanceOf[Ptr[UInt]] = userEvent
      !(sent + 12).asInstanceOf[Ptr[CInt]] = 42
      assert(SDL_PushEvent(sent) == 1, fromCString(SDL_GetError()))

      val received = alloc[Byte](SDL_EventSize)
      var code = -1
      while (code < 0 && SDL_PollEvent(received) == 1) {
        if (!received.asInstanceOf[Ptr[UInt]] == userEvent)
          code = !(received + 12).asInstanceOf[Ptr[CInt]]
      }
      println(s"user event: $code")
    } finally SDL_Quit()

    System.exit(args.head.toInt)
  }
}
