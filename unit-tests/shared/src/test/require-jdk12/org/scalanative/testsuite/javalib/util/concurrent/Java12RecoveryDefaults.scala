/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.{CompletionStage, Executor}
import java.util.function.Function

import CompletableFutureTestFixtures.RecoveryDefaults

private[concurrent] object Java12RecoveryDefaults extends RecoveryDefaults {
  override def exceptionallyAsync(
      stage: CompletionStage[Item],
      fn: Function[Throwable, _ <: Item]
  ): CompletionStage[Item] =
    stage.exceptionallyAsync(fn)

  override def exceptionallyCompose(
      stage: CompletionStage[Item],
      fn: Function[Throwable, _ <: CompletionStage[Item]]
  ): CompletionStage[Item] =
    stage.exceptionallyCompose(fn)

  override def exceptionallyComposeAsync(
      stage: CompletionStage[Item],
      fn: Function[Throwable, _ <: CompletionStage[Item]]
  ): CompletionStage[Item] =
    stage.exceptionallyComposeAsync(fn)

  override def exceptionallyComposeAsync(
      stage: CompletionStage[Item],
      fn: Function[Throwable, _ <: CompletionStage[Item]],
      executor: Executor
  ): CompletionStage[Item] =
    stage.exceptionallyComposeAsync(fn, executor)

}
