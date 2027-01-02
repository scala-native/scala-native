package scala.scalanative
package codegen
package llvm

import org.junit.Assert._
import org.junit.Test

class ModulePartitionTest {
  private final val MaxSize = 100

  private def defnsOf(
      source: nir.SourceFile,
      name: String,
      count: Int,
      size: Int
  ): Seq[nir.Defn] = {
    implicit val pos: nir.SourcePosition = nir.SourcePosition(source, 0, 0)
    val owner = nir.Global.Top(name)
    val metadata = nir.Defn.Var(
      nir.Attrs.None,
      owner.member(nir.Sig.Generated("type")),
      nir.Type.Ptr,
      nir.Val.Null
    )
    metadata +: (0 until count).map { i =>
      nir.Defn.Define(
        nir.Attrs.None,
        owner.member(nir.Sig.Method(s"m$i", Seq(nir.Type.Unit))),
        nir.Type.Function(Nil, nir.Type.Unit),
        Seq.fill(size)(nir.Inst.Ret(nir.Val.Unit))
      )
    }
  }

  private def file(
      path: String,
      count: Int = 3,
      size: Int = 10
  ): Seq[nir.Defn] =
    defnsOf(nir.SourceFile.Relative(path), path, count, size)

  private def files(dir: String, count: Int): Seq[nir.Defn] =
    (1 to count).flatMap(i => file(s"$dir/Source$i.scala"))

  private def partition(defns: Seq[nir.Defn]): Seq[ModulePartition] =
    ModulePartition(defns, MaxSize)

  private def contents(
      modules: Seq[ModulePartition]
  ): Map[String, Set[nir.Global]] =
    modules.map(m => m.id -> m.defns.map(_.name: nir.Global).toSet).toMap

  @Test def smallDirectoryIsOneModule(): Unit = {
    val modules = partition(files("a", 3) ++ files("b", 2))
    assertEquals(
      Seq("a", "b").map(_.hashCode().toHexString),
      modules.map(_.id)
    )
    assertEquals(Seq(90, 60), modules.map(_.size))
  }

  @Test def largeDirectoryIsSplit(): Unit = {
    val defns = files("a", 50) ++ files("b", 2)
    val modules = partition(defns)
    assertTrue(s"${modules.size} modules", modules.size > 50 * 30 / MaxSize)
    modules.foreach(m => assertTrue(s"${m.id}: ${m.size}", m.size <= MaxSize))

    val assigned = modules.flatMap(_.defns)
    assertEquals("lost or duplicated", defns.size, assigned.size)
    assertEquals(defns.map(_.name).toSet, assigned.map(_.name).toSet)
    assertEquals("unique ids", modules.size, modules.map(_.id).toSet.size)
  }

  // A file in two modules has two equal compilation units, see ModulePartition
  @Test def sourceFileIsNeverSplit(): Unit = {
    val defns = files("a", 50) ++ file("a/Large.scala", count = 50)
    val modules = partition(defns)
    val modulesOfSource = for {
      module <- modules
      source <- module.defns.map(_.pos.source).distinct
    } yield source -> module.id
    assertEquals(51, modulesOfSource.size)
    assertEquals(51, modulesOfSource.toMap.size)
    val large = modules.head
    assertEquals("largest first", 500, large.size)
    assertEquals("alone", 1, large.defns.map(_.pos.source).distinct.size)
  }

  @Test def definitionsWithoutPositionStayTogether(): Unit = {
    def generated(name: String) =
      defnsOf(nir.SourceFile.Virtual, name, count = 20, size = 10)
    val modules = partition(
      generated("A") ++ generated("B") ++
        // Without a directory too
        (1 to 20).flatMap(i => file(s"Source$i.scala"))
    )
    val virtual =
      modules.filter(_.defns.exists(_.pos.source == nir.SourceFile.Virtual))
    assertEquals(1, virtual.size)
    assertEquals(
      42,
      virtual.head.defns.count(_.pos.source == nir.SourceFile.Virtual)
    )
  }

  @Test def doesNotDependOnOrder(): Unit = {
    val defns = files("a", 50) ++ files("b", 20)
    val reversed = partition(defns.reverse)
    assertEquals(partition(defns).map(_.id), reversed.map(_.id))
    assertEquals(contents(partition(defns)), contents(reversed))
  }

  /** The modules an incremental build cannot reuse */
  private def changed(before: Seq[nir.Defn], after: Seq[nir.Defn]): Int = {
    val current = contents(partition(after))
    contents(partition(before)).count {
      case (id, names) => !current.get(id).contains(names)
    }
  }

  @Test def addedSourceFileChangesOnlyItsModule(): Unit = {
    val defns = files("a", 100)
    (101 to 200).foreach { i =>
      val extended = defns ++ file(s"a/Source$i.scala")
      assertTrue(s"added $i", changed(defns, extended) <= 1)
      assertTrue(s"removed $i", changed(extended, defns) <= 2)
    }
  }

  @Test def methodAddedToSourceFileChangesOnlyItsModule(): Unit = {
    val others = files("a", 100)
    (1 to 30).foreach { count =>
      def edited(count: Int) = others ++ file("a/Edited.scala", count)
      assertEquals(s"$count", 1, changed(edited(count), edited(count + 1)))
    }
  }

  // The id is a file name: one of two equal ones would be overwritten
  @Test def directoriesWithEqualHashesShareModules(): Unit = {
    assertEquals("Aa".hashCode(), "BB".hashCode())
    val small = partition(files("Aa", 1) ++ files("BB", 1))
    assertEquals(1, small.size)
    val modules = partition(files("Aa", 20) ++ files("BB", 20))
    assertEquals(modules.size, modules.map(_.id).toSet.size)
    assertEquals(40 * 4, modules.map(_.defns.size).sum)
  }
}
