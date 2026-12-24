package org.scalanative.testsuite.javalib.util.stream

// format: off
import java.{lang => jl}
import java.{util => ju}
import java.util.{concurrent => juc, function => juf}
import java.util.{Arrays, List, Spliterator}
import java.util.stream._
// format: on

import org.junit.Assert._
import org.junit.{Ignore, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class StreamTestOnJDK16 {

  final val epsilon = 0.00001 // tolerance for Floating point comparisons.

  // Since: Java 16
  @Test def streamMapMulti_Eliding(): Unit = {
    // By design, the mapper will return empty results for several items.

    val initialCount = 6
    val expectedCount = 3

    val data = new Array[String](initialCount)
    data(0) = "Hydrogen"
    data(1) = "Helium"
    data(2) = ""
    data(3) = "Rabbit"
    data(4) = "Beryllium"
    data(5) = "Boron"

    val s = Arrays.stream(data)

    // Here the result type matches the element type.
    // Next challenge, make the types differ.
    val mappedMulti =
      s.mapMulti((element: String, consumer: juf.Consumer[_ >: String]) =>
        if (element == "Rabbit") {
          for (j <- 1 to 3)
            consumer.accept(s"Rabbit_${j}")
        }
      )

    var count = mappedMulti.count()

    assertTrue("unexpected empty stream", count > 0)
    assertEquals("unexpected number of elements", expectedCount, count)
  }

  // Since: Java 16
  @Test def streamMapMulti_DifferingTypes(): Unit = {
    // Test the Java mapMulti() use case description.
    // expand one input element to zero or multiple output elements.

    case class Item(name: String, upc: Int)

    val initialCount = 6
    val expectedCount = 2

    val data = new Array[Item](initialCount)
    data(0) = Item("Hydrogen", 1)
    data(1) = Item("Helium", 2)
    data(2) = Item("", 3)
    data(3) = Item("Rabbit", 4)
    data(4) = Item("Beryllium", 5)
    data(5) = Item("Boron", 6)

    val s = Arrays.stream(data)

    // By design & intent, the element and result types differ.
    val mappedMulti =
      s.mapMulti((element: Item, consumer: juf.Consumer[_ >: String]) =>
        if (element.upc == 6) {
          for (j <- 1 to 2)
            consumer.accept(s"${element.name}_${j}")
        }
      )

    var count = mappedMulti.count()

    assertTrue("unexpected empty stream", count > 0)
    assertEquals("unexpected number of elements", expectedCount, count)
  }

  // Since: Java 16
  @Test def streamMapMultiToDouble(): Unit = {
    case class Item(name: String, upc: Int)

    val phi = 1.61803
    val expectedSum = 87.37362 // sum of after-mapped values, not pre-mapped

    val initialCount = 6

    val data = new Array[Item](initialCount)
    data(0) = Item("Hydrogen", 1)
    data(1) = Item("Helium", 2)
    data(2) = Item("", 3)
    data(3) = Item("Rabbit", 4)
    data(4) = Item("Beryllium", 5)
    data(5) = Item("Boron", 6)

    val s = Arrays.stream(data)

    // By design & intent, the element and result types differ.
    val mappedMultiToDouble = s.mapMultiToDouble((element, doubleConsumer) =>
      if (element.upc >= 3) {
        for (j <- 1 to 2) // One way to increase your gold.
          doubleConsumer.accept(j * element.upc * phi)
      }
    )

    var sum = mappedMultiToDouble.sum()

    assertEquals("unexpected sum", expectedSum, sum, epsilon)
  }

  // Since: Java 16
  @Test def streamMapMultiToInt(): Unit = {
    case class Item(name: String, upc: Double)

    val initialCount = 6

    val data = new Array[Item](initialCount)
    data(0) = Item("Hydrogen", 1.1)
    data(1) = Item("Helium", 2.2)
    data(2) = Item("", 3.3)
    data(3) = Item("Rabbit", 4.4)
    data(4) = Item("Beryllium", 5.5)
    data(5) = Item("Boron", 6.6)

    val expectedSum = (4 + 8) + (5 + 10) + (6 + 12) + (7 + 14)

    val s = Arrays.stream(data)

    // By design & intent, the element and result types differ.
    val mappedMultiToInt = s.mapMultiToInt((element, intConsumer) =>
      if (element.upc >= 3.0)
        for (j <- 1 to 2) // One way to increase your silver.
          intConsumer.accept(j * element.upc.ceil.toInt)
    )

    var sum = mappedMultiToInt.sum()

    assertEquals("unexpected sum", expectedSum, sum)
  }

  // Since: Java 16
  @Test def streamMapMultiToLong(): Unit = {
    case class Item(name: String, upc: Double)

    val initialCount = 6
    val willConvertToLong = (jl.Integer.MAX_VALUE + 1L).toDouble

    val data = new Array[Item](initialCount)
    data(0) = Item("Hydrogen", 1.1)
    data(1) = Item("Helium", 2.2)
    data(2) = Item("", 3.3)
    data(3) = Item("Rabbit", 4.4)
    data(4) = Item("Beryllium", 5.5)
    data(5) = Item("Boron", willConvertToLong)

    val expectedSum = (4 + 8) + (5 + 10) + (6 + 12) +
      ((3 * willConvertToLong.ceil).toLong)

    val s = Arrays.stream(data)

    // By design & intent, the element and result types differ.
    val mappedMultiToLong = s.mapMultiToLong((element, longConsumer) =>
      if (element.upc >= 3.0)
        for (j <- 1 to 2) // One way to increase your bronze.
          longConsumer.accept(j * element.upc.ceil.toLong)
    )

    var sum = mappedMultiToLong.sum()

    assertEquals("unexpected sum", expectedSum, sum)
  }

  // Since: Java 16
  @Test def streamToList_Empty(): Unit = {
    val expectedCount = 0
    val data = new Array[Object](expectedCount)

    val s = Arrays.stream(data)

    val list = s.toList()

    val it = list.iterator()
    assertFalse("unexpected non-empty list", it.hasNext())
  }

  // Since: Java 16
  @Test def streamToList_String(): Unit = {
    val expectedCount = 7

    val data = new Array[String](expectedCount)
    data(0) = "The"
    data(1) = "Difference"
    data(2) = "Between"
    data(3) = "me"
    data(4) = "and"
    data(5) = "a"
    data(6) = "madman"

    val s = Arrays.stream(data)

    val list = s.toList()

    var count = 0

    for (j <- 0 until data.size) {
      assertEquals("mismatched element", data(j), list.get(j).toString())
      count += 1
    }

    assertTrue("unexpected empty list", count > 0)
    assertEquals("unexpected number of elements", expectedCount, count)
  }

  // Since: Java 16
  @Test def streamToList_ResultisUnmodifiable(): Unit = {
    val expectedCount = 7

    val data = new Array[String](expectedCount)
    data(0) = "is"
    data(1) = "that"
    data(2) = "I"
    data(3) = "am"
    data(4) = "not"
    data(5) = "mad"
    data(6) = "!"

    val s = Arrays.stream(data)

    val list = s.toList()

    // can read
    val j = 3
    assertEquals("", data(j), list.get(j).toString())

    // but not modify
    assertThrows(
      classOf[UnsupportedOperationException],
      list.set(6, "melted clock")
    )

    assertThrows(classOf[UnsupportedOperationException], list.remove(6))
  }

  // SN Issue 4742
  @Test def streamFilter_ShrinkingDownstream(): Unit = {
    /* Issue 4742 provided reproduction code which used Stream.toList().
     * That method was introduced in JDK 16. The fundamental defect
     * was in Stream.filter(), which goes back to JDK 8.  Exercise
     * the fix here, as well as in StreamTest. The Test here stays
     * closer to the original reproducer.
     */

    val list = List.of("A", "B", "CCC", "DD", "EEE")
    val expectedList = List.of("A", "B", "DD")

    val afterFilter = list.stream().filter(i => i.length < 3).toList()

    assertEquals("filtered size", expectedList.size, afterFilter.size)
    assertEquals("contents", expectedList, afterFilter)
  }

  // SN Issue 4743
  @Test def streamDistinct_ShrinkingDownstream(): Unit = {
    // See notes in streamFilter_ToList test. Same song, next verse.

    val list = List.of("A", "D", "B", "C", "C", "B", "D", "E", "E")

    val expectedList = List.of("A", "D", "B", "C", "E")

    val distinctElements = list.stream().distinct().toList()

    assertEquals("distinct size", expectedList.size, distinctElements.size)
    assertEquals("contents", expectedList, distinctElements)
  }

  /* See SN PR #5647 for reasoning for all spliterator checks below
   */

  @Test def streamMap_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    for (j <- 1 to 4)
      sortedSet.add(jl.Integer.valueOf(j))

    val expectedCharacteristics = // Decimal: 16 Hex: F
      Spliterator.ORDERED

    val mapped =
      sortedSet
        .stream()
        .map[jl.Integer](x => -x)

    val resultCharacteristics = mapped.spliterator().characteristics()

    assertEquals(
      "map spliterator characteristics",
      expectedCharacteristics,
      resultCharacteristics
    )
  }

  @Test def streamMapToDouble_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    for (j <- 1 to 4)
      sortedSet.add(jl.Integer.valueOf(j))

    val expectedCharacteristics = // Decimal: 16 Hex: F
      Spliterator.ORDERED

    val mappedToDouble =
      sortedSet
        .stream()
        .mapToDouble(element => (3.0 * element.doubleValue()))

    val resultCharacteristics =
      mappedToDouble.spliterator().characteristics()

    assertEquals(
      "mapToDouble spliterator characteristics",
      expectedCharacteristics,
      resultCharacteristics
    )
  }

  @Test def streamMapToInt_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    for (j <- 1 to 4)
      sortedSet.add(jl.Integer.valueOf(j))

    val expectedCharacteristics = // Decimal: 16 Hex: F
      Spliterator.ORDERED

    val mappedToInt =
      sortedSet
        .stream()
        .mapToInt(element => (4 * element.intValue))

    val resultCharacteristics =
      mappedToInt.spliterator().characteristics()

    assertEquals(
      "mapToInt spliterator characteristics",
      expectedCharacteristics,
      resultCharacteristics
    )
  }

  @Test def streamMapToLong_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    for (j <- 1 to 4)
      sortedSet.add(jl.Integer.valueOf(j))

    val expectedCharacteristics = // Decimal: 16 Hex: F
      Spliterator.ORDERED

    val mappedToLong =
      sortedSet
        .stream()
        .mapToLong(element => (5L * element.longValue()))

    val resultCharacteristics =
      mappedToLong.spliterator().characteristics()

    assertEquals(
      "mapToLong spliterator characteristics",
      expectedCharacteristics,
      resultCharacteristics
    )
  }

  @Test def streamMapMulti_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    for (j <- 1 to 4)
      sortedSet.add(jl.Integer.valueOf(j))

    val expectedCharacteristics = // Decimal: 16 Hex: F
      Spliterator.ORDERED

    val mappedMulti =
      sortedSet
        .stream()
        .mapMulti(
          (element: jl.Integer, consumer: juf.Consumer[_ >: jl.Integer]) =>
            for (j <- 1 to 2)
              consumer.accept(-element)
        )

    val resultCharacteristics = mappedMulti.spliterator().characteristics()

    assertEquals(
      "multiMap spliterator characteristics",
      expectedCharacteristics,
      resultCharacteristics
    )
  }

  @Test def streamMapMultiToDouble_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    for (j <- 1 to 4)
      sortedSet.add(jl.Integer.valueOf(j))

    val expectedCharacteristics = // Decimal: 16 Hex: F
      Spliterator.ORDERED

    val mappedMultiToDouble =
      sortedSet
        .stream()
        .mapMultiToDouble((element, doubleConsumer) =>
          for (j <- 1 to 2)
            doubleConsumer.accept(2.0 * element.doubleValue())
        )

    val resultCharacteristics =
      mappedMultiToDouble.spliterator().characteristics()

    assertEquals(
      "multiMapToDouble spliterator characteristics",
      expectedCharacteristics,
      resultCharacteristics
    )
  }

  @Test def streamMapMultiToInt_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    for (j <- 1 to 4)
      sortedSet.add(jl.Integer.valueOf(j))

    val expectedCharacteristics = // Decimal: 16 Hex: F
      Spliterator.ORDERED

    val mappedMultiToInt =
      sortedSet
        .stream()
        .mapMultiToInt((element, intConsumer) =>
          for (j <- 1 to 2)
            intConsumer.accept(j)
        )

    val resultCharacteristics =
      mappedMultiToInt.spliterator().characteristics()

    assertEquals(
      "multiMapToInt spliterator characteristics",
      expectedCharacteristics,
      resultCharacteristics
    )
  }

  @Test def streamMapMultiToLong_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    for (j <- 1 to 4)
      sortedSet.add(jl.Integer.valueOf(j))

    val expectedCharacteristics = // Decimal: 16 Hex: F
      Spliterator.ORDERED

    val mappedMultiToLong =
      sortedSet
        .stream()
        .mapMultiToLong((element, longConsumer) =>
          for (j <- 1 to 2)
            longConsumer.accept(j.toLong)
        )

    val resultCharacteristics =
      mappedMultiToLong.spliterator().characteristics()

    assertEquals(
      "multiMapToLong spliterator characteristics",
      expectedCharacteristics,
      resultCharacteristics
    )
  }

  @Test def streamFlatMap_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    for (j <- 1 to 4)
      sortedSet.add(jl.Integer.valueOf(j))

    val expectedCharacteristics = // Decimal: 16 Hex: F
      Spliterator.ORDERED

    val mapper = new juf.Function[jl.Integer, Stream[jl.Integer]] {
      override def apply(v: jl.Integer): Stream[jl.Integer] =
        Stream.of(
          jl.Integer.valueOf(1),
          jl.Integer.valueOf(2),
          jl.Integer.valueOf(3),
          jl.Integer.valueOf(4)
        )
    }

    val flatMapped =
      sortedSet
        .stream()
        .flatMap(mapper)

    val resultCharacteristics = flatMapped.spliterator().characteristics()

    assertEquals(
      "flatMap spliterator characteristics",
      expectedCharacteristics,
      resultCharacteristics
    )
  }

  @Test def streamFlatMapToDouble_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    for (j <- 1 to 4)
      sortedSet.add(jl.Integer.valueOf(j))

    val expectedCharacteristics = // Decimal: 16 Hex: F
      Spliterator.ORDERED

    val mapper = new juf.Function[jl.Integer, DoubleStream] {
      override def apply(v: jl.Integer): DoubleStream =
        DoubleStream.of(1.0, 2.0, 3.0, 4.0)
    }

    val flatMappedToDouble =
      sortedSet
        .stream()
        .flatMapToDouble(mapper)

    val resultCharacteristics =
      flatMappedToDouble.spliterator().characteristics()

    assertEquals(
      "flatMapToDouble spliterator characteristics",
      expectedCharacteristics,
      resultCharacteristics
    )
  }

  @Test def streamFlatMapToInt_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    for (j <- 1 to 4)
      sortedSet.add(jl.Integer.valueOf(j))

    val expectedCharacteristics = // Decimal: 16 Hex: F
      Spliterator.ORDERED

    val mapper = new juf.Function[jl.Integer, IntStream] {
      override def apply(v: jl.Integer): IntStream =
        IntStream.of(1, 2, 3, 4)
    }

    val flatMappedToInt =
      sortedSet
        .stream()
        .flatMapToInt(mapper)

    val resultCharacteristics =
      flatMappedToInt.spliterator().characteristics()

    assertEquals(
      "flatMapToInt spliterator characteristics",
      expectedCharacteristics,
      resultCharacteristics
    )
  }

  @Test def streamFlatMapToLong_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    for (j <- 1 to 4)
      sortedSet.add(jl.Integer.valueOf(j))

    val expectedCharacteristics = // Decimal: 16 Hex: F
      Spliterator.ORDERED

    val mapper = new juf.Function[jl.Integer, LongStream] {
      override def apply(v: jl.Integer): LongStream =
        LongStream.of(1L, 2L, 3L, 4L)
    }

    val flatMappedToLong =
      sortedSet
        .stream()
        .flatMapToLong(mapper)

    val resultCharacteristics =
      flatMappedToLong.spliterator().characteristics()

    assertEquals(
      "flatMapToLong spliterator characteristics",
      expectedCharacteristics,
      resultCharacteristics
    )
  }

  @Test def streamFilter_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    locally {
      for (j <- 1 to 4)
        sortedSet.add(jl.Integer.valueOf(j))

      val expectedCharacteristics = // Decimal: 21 Hex: 0x15
        Spliterator.ORDERED |
          Spliterator.SORTED |
          Spliterator.DISTINCT

      val filtered =
        sortedSet
          .stream()
          .filter(x => (x < 3))

      val resultCharacteristics = filtered.spliterator().characteristics()

      assertEquals(
        "filter spliterator characteristics",
        expectedCharacteristics,
        resultCharacteristics
      )
    }

    locally {
      for (j <- 1 to 4)
        sortedSet.add(jl.Integer.valueOf(j))

      val filteredSpliter =
        sortedSet
          .stream()
          .filter(x => (x < 3))
          .spliterator()

      assertEquals(
        "filter getComparator - should not throw",
        null,
        filteredSpliter.getComparator()
      )
    }
  }

  @Test def streamLimit_SpliteratorCharacteristics(): Unit = {
    val sortedSet = new juc.ConcurrentSkipListSet[jl.Integer]()

    locally {
      for (j <- 1 to 10)
        sortedSet.add(jl.Integer.valueOf(j))

      val expectedCharacteristics = // Decimal: 21 Hex: 0x15
        Spliterator.ORDERED |
          Spliterator.SORTED |
          Spliterator.DISTINCT

      val limited =
        sortedSet
          .stream()
          .limit(5)

      val resultCharacteristics = limited.spliterator().characteristics()

      assertEquals(
        "limit spliterator characteristics",
        expectedCharacteristics,
        resultCharacteristics
      )
    }

    locally {
      val limitedSpliter =
        sortedSet
          .stream()
          .limit(6)
          .spliterator()

      assertEquals(
        "limit getComparator - should not throw",
        null,
        limitedSpliter.getComparator()
      )
    }
  }

  @Test def streamSorted_SpliteratorCharacteristics(): Unit = {
    val unsortedSrc = new ju.ArrayList[jl.Integer]()

    for (j <- 1 to 5)
      unsortedSrc.add(jl.Integer.valueOf(j))
    for (j <- 10 until 5 by -1)
      unsortedSrc.add(jl.Integer.valueOf(j))

    locally {

      assertFalse(
        "src should not have SORTED characteristic",
        unsortedSrc.spliterator.hasCharacteristics(Spliterator.SORTED)
      )

      val sortedCharacteristics = // may have additional, such as SIZED
        Spliterator.ORDERED |
          Spliterator.SORTED

      val sorted =
        unsortedSrc
          .stream()
          .sorted()

      assertTrue(
        "sorted spliterator has at least ORDERED and SORTED characteristics",
        sorted.spliterator().hasCharacteristics(sortedCharacteristics)
      )
    }

    locally {
      val sortedSpliter =
        unsortedSrc
          .stream()
          .sorted()
          .spliterator()

      assertEquals(
        "sorted getComparator - should not throw",
        null,
        sortedSpliter.getComparator()
      )
    }
  }

  @Test def streamSortedByComparator_SpliteratorCharacteristics(): Unit = {
    val unsortedSrc = new ju.ArrayList[jl.Integer]()

    for (j <- 1 to 5)
      unsortedSrc.add(jl.Integer.valueOf(j))
    for (j <- 10 until 5 by -1)
      unsortedSrc.add(jl.Integer.valueOf(j))

    val cmp = ju.Comparator.reverseOrder[Integer]()

    assertFalse(
      "src should not have SORTED characteristic",
      unsortedSrc.spliterator.hasCharacteristics(Spliterator.SORTED)
    )

    val sortedCharacteristics = // may have additional, such as SIZED
      Spliterator.ORDERED

    val sorted =
      unsortedSrc
        .stream()
        .sorted(cmp)

    assertTrue(
      "sorted spliterator has at least ORDERED characteristics",
      sorted.spliterator().hasCharacteristics(Spliterator.ORDERED)
    )
  }
}
