package scala.scalanative.cli.utils

private[utils] object LinktimePropertyParser {

  @inline
  private def getLtpPatternException(incorrectPattern: String) =
    new IllegalArgumentException(
      s"""|Link-time resolved properties must be of pattern keystring=boolean
          |\"${incorrectPattern}\" is incorrect.""".stripMargin
    )

  def parseAll(
      ltpStrings: List[String]
  ): Either[Throwable, Map[String, Any]] = {
    val eitherList =
      ltpStrings
        .map { inputPattern =>
          val separator = inputPattern.indexOf('=')
          if (separator <= 0) Left(getLtpPatternException(inputPattern))
          else
            Right(
              inputPattern.substring(0, separator) ->
                inputPattern.substring(separator + 1)
            )
        }

    flattenEither(eitherList)
  }

  private def flattenEither(
      eitherList: List[Either[Throwable, (String, Any)]]
  ): Either[Throwable, Map[String, Any]] = {
    val errors = eitherList.collect { case Left(error) => error }
    if (!errors.isEmpty) {
      Left(errors.head)
    } else {
      Right(eitherList.collect { case Right(value) => value }.toMap)
    }
  }
}
