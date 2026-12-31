package org.scalanative.testsuite.posixlib

import java.util.concurrent.locks.ReentrantLock

/** `setlocale` changes the locale of the whole process: held by a test class
 *  from its `BeforeClass` to its `AfterClass`, so that others do not change it
 *  meanwhile.
 */
private[posixlib] object ProcessLocale {
  private val lock = new ReentrantLock()

  def acquire(): Unit = lock.lock()
  def release(): Unit = if (lock.isHeldByCurrentThread()) lock.unlock()
}
