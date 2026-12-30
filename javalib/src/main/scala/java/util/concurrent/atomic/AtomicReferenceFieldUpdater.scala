/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */
package java.util.concurrent.atomic

import java.util.function.{BinaryOperator, UnaryOperator}

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.concurrent.atomic._
import scala.scalanative.unsafe.Ptr

object AtomicReferenceFieldUpdater {
  private def intrinsic = throw new AssertionError(
    "Intrinsic call was not handled by the toolchain"
  )

  def newUpdater[U <: AnyRef, W <: AnyRef](
      tclass: Class[U],
      vclass: Class[W],
      fieldName: String
  ): AtomicReferenceFieldUpdater[U, W] = intrinsic

  final class Impl[
      T <: AnyRef,
      V <: AnyRef
  ](binding: AnyRef => Ptr[V])
      extends AtomicReferenceFieldUpdater[T, V] {
    // Ptr[V] would need a class tag of V
    @alwaysinline private def pointer(obj: T): Ptr[AnyRef] = {
      if (obj == null) throw new ClassCastException()
      binding(obj).asInstanceOf[Ptr[AnyRef]]
    }
    def compareAndSet(obj: T, expect: V, update: V) =
      (!pointer(obj)).atomic.compareAndSet(expect, update)
    def weakCompareAndSet(obj: T, expect: V, update: V) =
      (!pointer(obj)).atomic.weakCompareAndSet(expect, update)
    def set(obj: T, value: V): Unit = (!pointer(obj)).atomic.store(value)
    def lazySet(obj: T, value: V): Unit =
      (!pointer(obj)).atomic.store(value, MemoryOrder.Release)
    def get(obj: T): V = (!pointer(obj)).atomic.load().asInstanceOf[V]
  }
}

abstract class AtomicReferenceFieldUpdater[
    T <: AnyRef,
    V <: AnyRef
] protected () {
  def compareAndSet(obj: T, expect: V, update: V): Boolean
  def weakCompareAndSet(obj: T, expect: V, update: V): Boolean
  def set(obj: T, newValue: V): Unit
  def lazySet(obj: T, newValue: V): Unit
  def get(obj: T): V

  def getAndSet(obj: T, newValue: V): V = {
    var prev: V = null.asInstanceOf[V]
    while ({
      prev = get(obj)
      !compareAndSet(obj, prev, newValue)
    }) ()
    prev
  }

  final def getAndUpdate(obj: T, updateFunction: UnaryOperator[V]): V = {
    var prev: V = null.asInstanceOf[V]
    while ({
      prev = get(obj)
      val next = updateFunction(prev)
      !compareAndSet(obj, prev, next)
    }) ()
    prev
  }

  final def updateAndGet(obj: T, updateFunction: UnaryOperator[V]): V = {
    var next: V = null.asInstanceOf[V]
    while ({
      val prev = get(obj)
      next = updateFunction(prev)
      !compareAndSet(obj, prev, next)
    }) ()
    next
  }

  final def getAndAccumulate(
      obj: T,
      x: V,
      accumulatorFunction: BinaryOperator[V]
  ): V = {
    var prev: V = null.asInstanceOf[V]
    while ({
      prev = get(obj)
      val next = accumulatorFunction(prev, x)
      !compareAndSet(obj, prev, next)
    }) ()
    prev
  }

  final def accumulateAndGet(
      obj: T,
      x: V,
      accumulatorFunction: BinaryOperator[V]
  ): V = {
    var next: V = null.asInstanceOf[V]
    while ({
      val prev = get(obj)
      next = accumulatorFunction(prev, x)
      !compareAndSet(obj, prev, next)
    }) ()
    next
  }
}
