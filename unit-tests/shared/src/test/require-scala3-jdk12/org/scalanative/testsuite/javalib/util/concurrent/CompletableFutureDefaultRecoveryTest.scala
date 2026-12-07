/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

package org.scalanative.testsuite.javalib.util.concurrent

import org.junit.BeforeClass

object CompletableFutureDefaultRecoveryTest {
  @BeforeClass def checkRuntime(): Unit = JSR166Test.checkRuntime()
}

class CompletableFutureDefaultRecoveryTest
    extends AbstractCompletableFutureDefaultRecoveryTest(Java12RecoveryDefaults)
