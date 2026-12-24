package java.util

trait SortedSet[E] extends Set[E] with SequencedSet[E] {

  override def addFirst(e: E): Unit =
    throw new UnsupportedOperationException()

  override def addLast(e: E): Unit =
    throw new UnsupportedOperationException()

  def comparator(): Comparator[_ >: E]

  def first(): E

  override def getFirst(): E =
    first()

  override def getLast(): E =
    last()

  def headSet(toElement: E): SortedSet[E]

  def last(): E

  override def removeFirst(): E = {
    val e = first()
    remove(e)
    e
  }

  override def removeLast(): E = {
    val e = last()
    remove(e)
    e
  }

  override def reversed(): SortedSet[E] =
    new ReverseOrderSortedSetView[E](this)

  override def spliterator(): Spliterator[E] = {
    val self = this

    val downstreamCharacteristics =
      Spliterator.DISTINCT |
        Spliterator.SORTED |
        Spliterator.ORDERED |
        Spliterator.SIZED |
        Spliterator.SUBSIZED

    new Spliterators.AbstractSpliterator[E](
      self.size(),
      downstreamCharacteristics
    ) {
      lazy val it = self.iterator()

      def tryAdvance(action: java.util.function.Consumer[_ >: E]): Boolean = {
        Objects.requireNonNull(action)
        if (!it.hasNext()) false
        else {
          action.accept(it.next())
          true
        }
      }

      override def getComparator(): Comparator[_ >: E] =
        self.comparator()
    }
  }

  def subSet(fromElement: E, toElement: E): SortedSet[E]

  def tailSet(fromElement: E): SortedSet[E]
}
