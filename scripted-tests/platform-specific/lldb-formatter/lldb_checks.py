# Checks what LLDB shows for the program in src/main/scala/Test.scala when
# ScalaNativeLLDBFormatter.py is loaded. Run by the `lldbCheck` task:
#
#   lldb --batch -o "command script import ScalaNativeLLDBFormatter.py" \
#                -o "command script import lldb_checks.py" <binary>
#
# The outcome is written to the file named by LLDB_CHECKS_RESULT: `OK`, or the
# list of failed checks.

import os
import re
import sys
import traceback

import lldb

# Binary version of Scala the program was built with. The collections of
# Scala 2.12 are laid out differently and are shown as plain objects.
SCALA = os.environ.get('LLDB_CHECKS_SCALA', '3')
MODERN_COLLECTIONS = SCALA != '2.12'
# Whether the collector stops the threads of the program by making them
# fault: `true` or `false`, anything else when that is not known.
TRAPS = os.environ.get('LLDB_CHECKS_TRAPS')
# What to check: `values`, what is shown for the program as it runs to its
# end, or `unrelated-fault`, that a crash of it is not taken for a safepoint.
MODE = os.environ.get('LLDB_CHECKS_MODE', 'values')


class Checks(object):
    '''Assertions about the variables of a stopped frame.'''

    def __init__(self, name, frame, harness):
        self.name = name
        self.frame = frame
        self.thread = frame.GetThread()
        self.harness = harness
        self.failures = harness.failures
        self.passed = 0

    def command(self, text):
        '''Output of an LLDB command, None when it failed.'''
        result = lldb.SBCommandReturnObject()
        # This script runs inside a command: the interpreter still has the
        # context from before the program was launched
        context = lldb.SBExecutionContext(self.frame)
        self.harness.debugger.GetCommandInterpreter().HandleCommand(text, context, result)
        if not result.Succeeded():
            self.fail('`%s` failed: %s' % (text, result.GetError()))
            return None
        return result.GetOutput() or ''

    def expect_failure(self, text, *fragments):
        '''The command fails, with an error that has every fragment.'''
        result = lldb.SBCommandReturnObject()
        context = lldb.SBExecutionContext(self.frame)
        self.harness.debugger.GetCommandInterpreter().HandleCommand(text, context, result)
        error = result.GetError() or ''
        self.expect_true(not result.Succeeded() and all(f in error for f in fragments),
                         '`%s`: expected an error with %r, got: %s%s' % (
                             text, fragments, error, result.GetOutput() or ''))

    def expect_command(self, text, *fragments):
        '''The command succeeds and prints every fragment, in that order.'''
        output = self.command(text)
        if output is None:
            return None
        position = 0
        for fragment in fragments:
            found = output.find(fragment, position)
            if found < 0:
                self.fail('`%s`: expected %r in:\n%s' % (text, fragment, output))
                return output
            position = found + len(fragment)
        self.passed += 1
        return output

    def expect_line(self, text, *fragments):
        '''The command prints a line with every fragment, in that order.'''
        output = self.command(text)
        if output is None:
            return
        pattern = '.*'.join(re.escape(fragment) for fragment in fragments)
        self.expect_true(any(re.search(pattern, line) for line in output.splitlines()),
                         '`%s`: expected a line with %r in:\n%s' % (text, fragments, output))

    def expect_no_output(self, text, *fragments):
        output = self.command(text)
        if output is None:
            return
        for fragment in fragments:
            if fragment in output:
                self.fail('`%s`: unexpected %r in:\n%s' % (text, fragment, output))
                return
        self.passed += 1

    def expect_true(self, condition, message):
        if condition:
            self.passed += 1
        else:
            self.fail(message)

    def fail(self, message):
        self.failures.append('%s: %s' % (self.name, message))
        print('[lldb-check] FAIL %s: %s' % (self.name, message))

    def lookup(self, path):
        '''`variable/child/child`: children as LLDB names them, e.g. `objs/[2]/x`.'''
        parts = path.split('/')
        value = self.frame.FindVariable(parts[0])
        for part in parts[1:]:
            if not value.IsValid():
                break
            value = value.GetChildMemberWithName(part)
        if not value.IsValid():
            self.fail('%s: not found' % path)
            return None
        return value

    @staticmethod
    def shown(value):
        '''What `frame variable` prints after the address: the summary, else the value.'''
        summary = value.GetSummary()
        return summary if summary else value.GetValue()

    def expect(self, path, expected):
        value = self.lookup(path)
        if value is not None:
            actual = self.shown(value)
            self.expect_true(actual == expected,
                             '%s: expected %r, got %r' % (path, expected, actual))

    def expect_contains(self, path, fragment):
        value = self.lookup(path)
        if value is not None:
            actual = self.shown(value) or ''
            self.expect_true(fragment in actual,
                             '%s: expected %r in %r' % (path, fragment, actual))

    def expect_type(self, path, expected):
        value = self.lookup(path)
        if value is not None:
            actual = value.GetTypeName()
            self.expect_true(actual == expected,
                             '%s: expected type %r, got %r' % (path, expected, actual))

    def expect_children(self, path, expected, ordered=True):
        '''`expected`: pairs of child name and what is shown for it.'''
        value = self.lookup(path)
        if value is None:
            return
        actual = []
        for index in range(value.GetNumChildren()):
            child = value.GetChildAtIndex(index)
            actual.append((child.GetName(), self.shown(child)))
        expected = list(expected)
        if not ordered:
            actual, expected = sorted(actual), sorted(expected)
        self.expect_true(actual == expected,
                         '%s: expected children %r, got %r' % (path, expected, actual))

    def expect_unique(self, name):
        '''One variable of that name is visible in the frame.'''
        variables = self.frame.GetVariables(True, True, False, True)
        count = sum(1 for index in range(variables.GetSize())
                    if variables.GetValueAtIndex(index).GetName() == name)
        self.expect_true(count == 1,
                         '%s: expected one variable of that name, found %d' % (name, count))

    def expect_child_count(self, path, expected):
        value = self.lookup(path)
        if value is not None:
            actual = value.GetNumChildren()
            self.expect_true(actual == expected,
                             '%s: expected %d children, got %d' % (path, expected, actual))

def check_primitives(c):
    c.expect('int', '42')
    c.expect('long', '1234567890123')
    c.expect('double', '1.5')
    c.expect('float', '2.5')
    c.expect('bool', 'true')
    c.expect_contains('char', "'x'")
    # Not the C character '\a'
    c.expect('byte', '7')
    c.expect('short', '300')
    # A constant has no instruction of its own, but is still a variable
    c.expect('str', '"Hello, World!"')
    c.expect_type('str', 'java.lang.String *')
    # Shares the characters of `str`, from an offset
    c.expect('sub', '"World!"')
    c.expect('empty', '""')
    c.expect('unicode', u'"zażółć \U0001f642"')
    c.expect('escaped', '"tab\\there \\"quoted\\""')
    c.expect_child_count('str', 0)
    # Unused, but named in the sources
    c.expect('unused', '0')
    c.expect('counter', '5')
    c.expect_unique('counter')
    c.expect('label', '"init!"')
    c.expect_unique('label')
    # Parameters stay available for the whole function
    c.expect('n', '0')
    c.expect('this', 'Test')


def check_objects(c):
    c.expect('boxedInt', '1000')
    c.expect('boxedLong', '42')
    c.expect('boxedDouble', '1.5')
    c.expect('boxedBool', 'true')
    c.expect('boxedChar', "'x'")
    c.expect('uint', '3000000000')
    c.expect('some', 'Some(1)')
    c.expect('someStr', 'Some("x")')
    c.expect('none', 'None')
    c.expect('tuple', '(1, "two")')
    c.expect('triple', '(1, 2.0, "three")')
    c.expect_children('tuple', [('_1', '1'), ('_2', '"two"')])
    # Case classes list the values of their parameters
    c.expect('point', 'Point(1, 2)')
    c.expect('person', 'Person("Ada", 36, Some("ada"))')
    c.expect_children('person', [('name', '"Ada"'), ('age', '36'), ('nick', 'Some("ada")')])
    c.expect('person/nick/value', '"ada"')
    # Other classes name their fields, inherited ones first
    c.expect('shape', 'Circle(radius = 2.0)')
    c.expect('any', 'Dog(name = "Rex", legs = 4, breed = "collie")')
    c.expect_children('any', [('name', '"Rex"'), ('legs', '4'), ('breed', '"collie"')])
    # The runtime class decides, not the type of the field
    c.expect('holder', 'Holder(any = Point(5, 6), shape = Circle(radius = 1.0), missing = null)')
    c.expect_type('holder/any', 'java.lang.Object *')
    c.expect('holder/any', 'Point(5, 6)')
    c.expect_children('holder/any', [('x', '5'), ('y', '6')])
    c.expect_type('holder/shape', 'Shape *')
    c.expect_children('holder/shape', [('radius', '1')])
    c.expect('module', 'Registry(counter = 42, label = "registry")')
    c.expect('cls', 'class java.lang.String')
    c.expect('ex', 'java.lang.IllegalStateException: boom')
    c.expect('ex/s', '"boom"')
    c.expect('either', 'Right(1)')
    c.expect('left', 'Left("nope")')
    c.expect('builder', 'StringBuilder("abc")')
    c.expect('wideBuilder', 'StringBuilder("a\u0105c")')


def check_collections(c):
    c.expect('ints', 'Array(1, 2, 3)')
    c.expect_children('ints', [('[0]', '1'), ('[1]', '2'), ('[2]', '3')])
    c.expect('strs', 'Array("a", "b")')
    c.expect('objs', 'Array(1, "two", Point(3, 4))')
    c.expect('objs/[2]/x', '3')
    c.expect('bytes', 'Array(1, 2, 3)')
    c.expect_children('bytes', [('[0]', '1'), ('[1]', '2'), ('[2]', '3')])
    c.expect('manyInts', 'Array(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, ... 90 more)')
    c.expect_child_count('manyInts', 100)
    c.expect('rows', 'Array(Array(1, 2), Array(3))')
    c.expect_children('rows/[0]', [('[0]', '1'), ('[1]', '2')])
    c.expect_command('sn obj strs', 'class [Ljava.lang.String; extends [Ljava.lang.Object; ',
                     '2 elements', '[0] = "a"')
    c.expect('list', 'List(1, 2, 3)')
    c.expect_children('list', [('[0]', '1'), ('[1]', '2'), ('[2]', '3')])
    c.expect('listStr', 'List("a", "b")')
    c.expect('nil', 'List()')
    c.expect_child_count('nil', 0)
    c.expect('longList', 'List(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, ...)')
    c.expect_child_count('longList', 1000)
    c.expect('nested', 'List(Some(1), None)')
    c.expect('smallMap', 'Map("a" -> 1, "b" -> 2)')
    c.expect_children('smallMap', [('["a"]', '1'), ('["b"]', '2')])
    c.expect('set', 'Set(1, 2, 3)')
    c.expect('range', 'Range(1 to 10)')
    c.expect('jlist', 'ArrayList("x", "y")')
    c.expect_children('jlist', [('[0]', '"x"'), ('[1]', '"y"')])
    c.expect('jmap', 'HashMap("k" -> 1)')
    c.expect_children('jmap', [('["k"]', '1')])
    if MODERN_COLLECTIONS:
        c.expect('buf', 'ArrayBuffer("a", "b", "c")')
        c.expect_children('buf', [('[0]', '"a"'), ('[1]', '"b"'), ('[2]', '"c"')])
        c.expect('vector', 'Vector(1, 2, 3)')
        c.expect('wideVector', 'Vector(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, ... 90 more)')
        c.expect_child_count('wideVector', 100)
        c.expect('wideVector/[99]', '100')
        c.expect('emptyMap', 'Map()')
        c.expect_contains('bigMap', 'HashMap(')
        c.expect_children('bigMap', [('[%d]' % i, '"%d"' % i) for i in range(1, 11)], ordered=False)
        c.expect_contains('bigSet', 'HashSet(')
        c.expect_child_count('bigSet', 10)
        c.expect('mmap', 'HashMap("a" -> 1, "b" -> 2)')
        c.expect_children('mmap', [('["a"]', '1'), ('["b"]', '2')], ordered=False)
        c.expect_contains('mset', 'HashSet(')
        c.expect_child_count('mset', 2)


def check_handlers(c):
    c.expect('boxedShort', '300')
    c.expect('boxedByte', '7')
    c.expect('boxedFloat', '2.5')
    c.expect('ubyte', '200')
    c.expect('ushort', '60000')
    c.expect('ulong', '18446744073709551615')
    c.expect('usize', '5')
    c.expect('unitHolder', 'Holder(any = (), shape = null, missing = null)')
    # Specialized: the values are in fields of their own
    c.expect('intPair', '(1, 2)')
    c.expect_children('intPair', [('_1', '1'), ('_2', '2')])
    c.expect('wide', '(1, "b", \'c\', 4.0, 5)')
    c.expect('exclusive', 'Range(0 until 10)')
    c.expect('stepped', 'Range(1 to 9 by 2)')
    c.expect('concurrent', 'ConcurrentHashMap("c" -> 3)')
    c.expect_children('concurrent', [('["c"]', '3')])
    # More keys in one bucket than it keeps in a list: a tree of them
    c.expect_children('treeBins',
                      [('[Colliding(%d)]' % i, '%d' % i) for i in range(1, 13)], ordered=False)
    # Keys shown alike are still children of different names
    alike = c.lookup('alikeKeys')
    if alike is not None:
        children = [alike.GetChildAtIndex(index) for index in range(alike.GetNumChildren())]
        names = sorted(child.GetName() for child in children)
        values = sorted(c.shown(child) for child in children)
        c.expect_true(names == ['[1 #2]', '[1]'] and values == ['"int"', '"long"'],
                      'alikeKeys: children %r, shown as %r' % (names, values))
        # The key alone does not say which one
        c.expect_failure('sn print alikeKeys(1)', 'several entries', '(1 #1), (1 #2)')
        first = c.command('sn print alikeKeys(1 #1)') or ''
        second = c.command('sn print alikeKeys(1 #2)') or ''
        c.expect_true(('"int"' in first) != ('"int"' in second) and
                      ('"long"' in first) != ('"long"' in second),
                      'alikeKeys: each key selects its own value:\n%s%s' % (first, second))
    c.expect('scalaBuilder', 'StringBuilder("xyz")')
    c.expect('thread', 'Thread("main", #0)')
    c.expect('enumValue', 'SECONDS')
    c.expect('bools', 'Array(true, false)')
    c.expect('chars', "Array('a', '\\n', '\\'')")
    c.expect('shorts', 'Array(1, 2)')
    c.expect('longs', 'Array(1, 2)')
    c.expect('floats', 'Array(0.1, 1.0)')
    c.expect('doubles', 'Array(NaN, Infinity, -0.5)')
    # Cut where a summary would get too long
    c.expect_contains('longString', 'abab..."')
    if MODERN_COLLECTIONS:
        c.expect('arraySeq', 'ArraySeq(1, 2, 3)')
        c.expect_children('arraySeq', [('[0]', '1'), ('[1]', '2'), ('[2]', '3')])
        c.expect('indexed', 'ArraySeq("x", "y")')
        c.expect('wrapped', 'ArraySeq("p", "q")')
        c.expect('emptySet', 'Set()')
        # Too deep a tree to walk for a summary
        c.expect('deepVector', 'Vector(2000 elements)')
        # Hash collisions: the entries of a bucket are in a list of their own
        c.expect_contains('collidingMap', 'HashMap(Colliding(')
        c.expect_children('collidingMap',
                          [('[Colliding(%d)]' % i, '%d' % i) for i in range(1, 6)], ordered=False)
        c.expect_contains('collidingSet', 'HashSet(Colliding(')
        c.expect_child_count('collidingSet', 5)
    else:
        c.expect('wrapped', 'WrappedArray("p", "q")')


def breakpoint_id(output):
    '''The breakpoint a command reported as `Breakpoint <id>: ...`.'''
    for line in (output or '').splitlines():
        if line.startswith('Breakpoint '):
            return int(line.split()[1].rstrip(':'))
    return None


def check_lambdas(c):
    # Named after the enclosing class, like the classes of older compilers
    for name in ('nonCapturing', 'capturing', 'inBody'):
        c.expect_contains(name, 'Test$$$Lambda$')
    c.expect_contains('capturing', '40')
    c.expect_contains('inBody', '"sum"')


def check_lambda_body(c):
    c.expect('x', '2')
    c.expect('sum', '42')
    # The captured values are parameters of the body
    c.expect_command('frame variable', '= 40', '"sum"')
    c.expect_command('sn bt', 'Test$.lambdas(n=0) at Test.scala')


def check_lambda_call(c):
    # Through the method of the lambda's class, at the lambda's position, into its body
    c.thread.StepInto()
    c.frame = c.thread.GetFrameAtIndex(0)
    c.expect_command('frame info', 'Test$$$Lambda$', 'at Test.scala:')
    # Into the `$anonfun` method of the body, through forwarders
    for _ in range(4):
        if '$anonfun' in (c.command('frame info') or ''):
            break
        c.thread.StepInto()
        c.frame = c.thread.GetFrameAtIndex(0)
    c.expect_command('frame info', 'anonfun', 'at Test.scala:')


def check_frames(c):
    # Scala names instead of mangled symbols, arguments by their summary
    c.expect_command('bt',
                     'Test$.inner(n=1, label="deep") at Test.scala',
                     'Test$.outer(n=0) at Test.scala',
                     'Test$.main(args=Array()) at Test.scala')
    c.expect_no_output('bt', '_SM5Test')
    c.expect_command('thread list', 'Test$.inner(n=1, label="deep")')
    c.expect_command('frame info', 'Test$.inner(n=1, label="deep")')
    # Without the frames of the runtime below `main`
    c.expect_command('sn bt', 'Test$.inner(n=1, label="deep") at Test.scala:',
                     'Test$.outer(n=0)', 'Test$.main(args=Array())')
    c.expect_no_output('sn bt', 'scalanative_', 'scala.scalanative.runtime')
    c.expect_command('sn bt -f', 'Test$.inner', 'Test$.main', 'main')
    c.expect_command('sn bt 1', 'Test$.inner')
    c.expect_no_output('sn bt 1', 'Test$.outer')
    c.expect_command('sn demangle _SM5Test$D4mainLAL16java.lang.String_uEO',
                     'Test$.main(Array[java.lang.String]): Unit')
    c.expect_command('sn demangle _SM5Test$D3sumVi4_iEO',
                     'Test$.sum(<4 x Int>): Int')
    c.expect_command('sn help', 'sn bt', 'sn break', 'sn catch', 'sn print')
    # Fields and elements as written in Scala, references need no `->`
    c.expect_command('sn print label', '(java.lang.String *) label = "deep"')
    c.expect_command('sn print result', '= 4')

    # LLDB itself only knows the name of the method, in whatever class
    c.expect_command('breakpoint set -n breakTarget', 'Breakpoint ', 'where = ')
    # By source name: the object without its `$`, no package, no signature
    output = c.expect_command('sn break Test.breakTarget', '1 location',
                              'Test$.breakTarget(Int): Int')
    c.harness.on_breakpoint(breakpoint_id(output), 'sn break', check_break_target)


def check_break_target(c):
    c.expect_command('frame info', 'Test$.breakTarget(n=0)')


def check_stepping(c):
    # The call boxes its argument before it reaches the method: none of
    # that is of interest
    c.thread.StepInto()
    c.frame = c.thread.GetFrameAtIndex(0)
    c.expect_command('frame info', 'Test$.stepTarget(value=1)')


def check_exceptions(c):
    # Only for the class asked for: the next throw is of another one
    output = c.expect_command('sn catch IllegalStateException', 'IllegalStateException')
    c.harness.other_exception = breakpoint_id(output)
    c.harness.on_breakpoint(c.harness.other_exception, None, check_not_thrown)


def check_thrown_again(c):
    c.command('breakpoint delete %d' % c.harness.other_exception)
    del c.harness.checks[c.harness.other_exception]
    # By the simple name of a superclass
    output = c.expect_command('sn catch RuntimeException', 'RuntimeException')
    c.harness.on_breakpoint(breakpoint_id(output), 'sn catch', check_thrown)


def check_thrown(c):
    c.expect_command('bt', 'scalanative_throw', 'Test$.thrower(n=0)',
                     'Test$.exceptions(n=0)')
    c.expect_command('sn bt', 'Test$.thrower(n=0)')


def check_not_thrown(c):
    c.fail('`sn catch IllegalStateException` stopped for another exception')


def check_print_objects(c):
    c.expect_command('sn print person.nick.value', 'person.nick.value = "ada"')
    c.expect_command('sn print holder.any', 'holder.any = Point(5, 6)', 'x = 5', 'y = 6')
    c.expect_command('sn print -d 2 holder', 'any = Point(5, 6)', 'x = 5',
                     'shape = Circle(radius = 1.0)', 'radius = 1')
    c.expect_command('sn p tuple._2', '= "two"')


def check_print_collections(c):
    c.expect_command('sn print objs(2).x', '= 3')
    c.expect_command('sn print list(1)', '= 2')
    c.expect_command('sn print smallMap("a")', '= 1')
    c.expect_command('sn print jlist(0)', '= "x"')


def check_safepoints(c):
    # Reached without stopping for the faults of the safepoint polls: the
    # harness fails on any stop that is not one of its breakpoints
    c.expect_command('frame info', 'Test$.safepoints(n=0)')
    # The stops for these faults were recognized, and there were none to
    # mistake for them when the collector stops the threads otherwise
    # Where LLDB does not say which address a fault is at, only the load of
    # a poll is taken for one: (mnemonic, operands) -> register read through
    loads = {('ldr', 'x16, [x8]'): 'x8', ('movq', '(%rax), %rcx'): 'rax',
             ('mov', 'rcx, qword ptr [rax]'): 'rax',
             # Reads at an offset, writes, or does both
             ('ldr', 'x16, [x8, #8]'): None, ('str', 'x16, [x8]'): None,
             ('pushq', '(%rax)'): None, ('movq', '%rcx, (%rax)'): None,
             ('addq', '(%rax), %rcx'): None, ('movq', '8(%rax), %rcx'): None}
    for module in formatter_modules():
        found = dict((inst, module.loaded_through(*inst)) for inst in loads)
        c.expect_true(found == loads, 'instructions taken for polls: %r' % found)
    resumed = sum(getattr(module, 'safepoint_stops_resumed', 0)
                  for module in formatter_modules())
    if TRAPS == 'true':
        c.expect_true(resumed > 0, 'no stop was taken for a safepoint poll')
    elif TRAPS == 'false':
        c.expect_true(resumed == 0, '%d stops were taken for safepoint polls' % resumed)


def check_threads(c):
    # Name, Java identifier, state, and the debugger's thread
    c.expect_command('sn threads', '"main" #0 RUNNABLE, thread #1',
                     'at Test$.threads(n=0) at Test.scala')
    c.expect_command('sn threads', '"parked-worker" #', 'WAITING (parked), thread #',
                     '- parking to wait for java.util.concurrent.CountDownLatch$Sync@0x')
    c.expect_command('sn threads', '"blocked-worker" #', 'BLOCKED (on a monitor), thread #',
                     '- waiting to lock java.lang.Object@0x', 'held by "main"')
    c.expect_command('sn threads', '"waiting-worker" #', 'daemon WAITING (in Object.wait)',
                     '- waiting on java.util.concurrent.CountDownLatch@0x')
    c.expect_no_output('sn threads', 'Found a deadlock')
    # As jstack: a backtrace for each thread
    c.expect_command('sn threads -b', '"parked-worker"',
                     'java.util.concurrent.CountDownLatch.await() at CountDownLatch.scala',
                     'java.lang.Thread.run()', '"blocked-worker"')
    c.expect_command('sn monitors', '"blocked-worker" #', 'is waiting to lock java.lang.Object@0x',
                     'held by "main"')
    c.expect_command('sn monitors', '"waiting-worker" #',
                     'is waiting on java.util.concurrent.CountDownLatch@0x')
    # The lock taken by this frame
    c.expect_command('sn obj lock', 'class java.lang.Object', 'size: ', 'monitor: held by "main"')
    # Inflated by the thread that waits on it
    c.expect_command('sn obj latch', 'java.util.concurrent.CountDownLatch',
                     'monitor: not held, inflated at 0x', 'sync = ')
    # Each thread as the collector sees it
    c.expect_command('sn gc', 'Heap: ', 'Collection in progress: no',
                     'Threads known to the collector: ')
    c.expect_command('sn gc', '"main", thread #1: runs Scala code')
    c.expect_command('sn gc', '"parked-worker", thread #', 'in native code or blocked')


def check_deadlock(c):
    c.expect_command('sn threads', 'Found a deadlock:',
                     'is waiting to lock java.lang.Object@0x', 'held by "deadlock-')
    # Each one waits for the lock the other one holds
    for waiting, owner in (('a', 'b'), ('b', 'a')):
        c.expect_line('sn monitors', '"deadlock-%s" #' % waiting, ' is waiting to lock ',
                      'held by "deadlock-%s"' % owner)
        c.expect_line('sn threads', '"deadlock-%s" is waiting to lock ' % waiting,
                      'held by "deadlock-%s"' % owner)


def check_virtual(c):
    if SCALA != '3':
        return
    c.expect_command('sn vthreads', 'virtual "virtual-a" #', 'PARKED, suspended, thread #',
                     'at Test$.parkedDeep(latch=CountDownLatch(', 'depth=2) at Test.scala')
    c.expect_command('sn vthreads', 'virtual "virtual-b" #')
    c.expect_command('sn vthreads', 'virtual "virtual-mounted" #', 'mounted on thread #')
    # Virtual threads hold locks whether they are suspended or not
    c.expect_command('sn obj suspendedLock', 'monitor: held by "virtual-b"')
    c.expect_command('sn obj mountedLock', 'monitor: held by "virtual-mounted"')
    # Like any thread of the debugger: listed, with frames and their variables
    c.expect_command('thread list', 'virtual "virtual-a" #')
    c.expect_command('thread list', 'virtual "virtual-b" #')
    thread = None
    for candidate in c.thread.GetProcess():
        if 'virtual-a' in (candidate.GetName() or ''):
            thread = candidate
    c.expect_true(thread is not None, 'no thread stands for the virtual thread')
    if thread is None:
        return
    frames = [frame for frame in thread if 'parkedDeep' in (frame.GetFunctionName() or '')]
    c.expect_true(len(frames) == 3, 'expected 3 frames of parkedDeep, found %d' % len(frames))
    markers = [frame.FindVariable('marker').GetValue() for frame in frames]
    c.expect_true(markers == ['42', '41', '40'], 'variables of the frames: %r' % markers)
    names = [frame.GetFunctionName() or '' for frame in thread]
    c.expect_true(any('VirtualThread' in name for name in names),
                  'the backtrace does not reach the code running the thread: %r' % names)
    # The platform threads are still there
    c.expect_command('sn threads', '"main" #0 RUNNABLE, thread #1',
                     '2 suspended continuations')


def check_continuation_threads_switch(c):
    setting = 'settings show target.process.python-os-plugin-path'
    # LLDB loads the script anew when the setting changes: what it knew about
    # the classes of the program goes with it
    c.harness.used_handlers |= used_handlers()
    c.expect_command('sn vthreads off', 'no longer shown')
    c.expect_no_output(setting, '.py"')
    if SCALA == '3':
        c.expect_no_output('thread list', 'virtual "virtual-a" #')
    c.expect_command('sn vthreads on', 'are shown as threads')
    c.expect_command(setting, '.py"')
    if SCALA == '3':
        c.expect_command('thread list', 'virtual "virtual-a" #')


# Checks by the name of the `// break: <name>` line they run at.
CHECKS = [
    ('primitives', check_primitives),
    ('objects', check_objects),
    ('objects', check_print_objects),
    ('collections', check_collections),
    ('collections', check_print_collections),
    ('handlers', check_handlers),
    ('lambdas', check_lambdas),
    ('lambda body', check_lambda_body),
    ('lambda call', check_lambda_call),
    ('specialized lambda call', check_lambda_call),
    ('frames', check_frames),
    ('stepping', check_stepping),
    ('exceptions', check_exceptions),
    ('thrown again', check_thrown_again),
    ('safepoints', check_safepoints),
    ('threads', check_threads),
    ('deadlock', check_deadlock),
    ('virtual', check_virtual),
    ('virtual', check_continuation_threads_switch),
]


def formatter_modules():
    '''The script under test: it is loaded under the name of its file, or of
    the program when LLDB took it from the debug symbols.'''
    return [module for module in list(sys.modules.values())
            if hasattr(module, '_HANDLERS') and hasattr(module, '_runtimes')]


def _handler_family(name):
    # Tuple1 to Tuple22, Map1 to Map4, Set1 to Set4 share a summary
    return re.sub(r'[0-9]+$', '#', name)


def used_handlers():
    '''The classes with a summary of their own that the script has met an
    instance of, since it was last loaded.'''
    used = set()
    for module in formatter_modules():
        # What the script learned about each class it met in the program
        for runtime in module._runtimes.values():
            for info in runtime.classes.values():
                for name in info.ancestors:
                    if module._HANDLERS.get(name) is info.handler:
                        used.add(_handler_family(name))
                        break
    return used


def unchecked_handlers(used):
    '''The classes the script has a summary of its own for that no value
    shown by the checks is an instance of.

    A summary reads the fields of a class of the runtime or of the libraries.
    When such a class changes, its instances fall back to the summary of a
    plain object: the checks tell, but only for the classes they show.
    '''
    expected = set()
    for module in formatter_modules():
        expected.update(_handler_family(name) for name in module._HANDLERS)
    # Only in the collections of Scala 2.12
    expected.discard('scala.collection.mutable.WrappedArray')
    return sorted(expected - used)


class Harness(object):
    def __init__(self, debugger):
        self.debugger = debugger
        self.failures = []
        self.passed = 0
        # Breakpoint id -> checks to run when it is hit, as (name, function)
        self.checks = {}
        self.expected = []
        self.visited = set()
        # Handlers seen in use before the script was loaded again
        self.used_handlers = set()

    def on_breakpoint(self, breakpoint, name, check):
        '''Runs `check` when the breakpoint is hit; with a name, it has to be.'''
        if breakpoint is None:
            self.failures.append('%s: no breakpoint was created' % name)
            return
        self.checks.setdefault(breakpoint, []).append((name, check))
        if name is not None and name not in self.expected:
            self.expected.append(name)


def run_checks(debugger):
    harness = Harness(debugger)
    failures = harness.failures
    if not formatter_modules():
        return 0, ['ScalaNativeLLDBFormatter.py is not loaded']
    target = debugger.GetSelectedTarget()
    if not target.IsValid():
        return 0, ['no target']
    debugger.SetAsync(False)

    source = lldb.SBFileSpec('Test.scala')
    breakpoints = {}
    for name, check in CHECKS:
        if name not in breakpoints:
            breakpoint = target.BreakpointCreateBySourceRegex('// break: %s' % name, source)
            if breakpoint.GetNumLocations() == 0:
                failures.append('%s: no location for the breakpoint' % name)
            breakpoints[name] = breakpoint.GetID()
        harness.on_breakpoint(breakpoints[name], name, check)

    launch_info = lldb.SBLaunchInfo(None)
    launch_info.SetWorkingDirectory(os.getcwd())
    error = lldb.SBError()
    process = target.Launch(launch_info, error)
    if not error.Success():
        return 0, failures + ['cannot launch the program: %s' % error.GetCString()]

    while process.GetState() == lldb.eStateStopped:
        thread = None
        for candidate in process:
            if candidate.GetStopReason() == lldb.eStopReasonBreakpoint:
                thread = candidate
                break
        if thread is None:
            stopped = process.GetSelectedThread()
            failures.append('unexpected stop: %s' % stopped.GetStopDescription(200))
            process.Kill()
            break
        process.SetSelectedThread(thread)
        # Pairs of breakpoint and location: several can be at one address
        hit = [thread.GetStopReasonDataAtIndex(index)
               for index in range(0, thread.GetStopReasonDataCount(), 2)]
        for name, check in [entry for breakpoint in hit
                            for entry in harness.checks.get(breakpoint, [])]:
            checks = Checks(name or 'unexpected', thread.GetFrameAtIndex(0), harness)
            try:
                check(checks)
            except Exception:
                checks.fail('exception:\n%s' % traceback.format_exc())
            harness.passed += checks.passed
            harness.visited.add(name)
        process.Continue()

    for name in harness.expected:
        if name not in harness.visited:
            failures.append('%s: breakpoint was not reached' % name)
    # The collections of Scala 2.12 are not known to the script
    if MODERN_COLLECTIONS and not failures:
        missing = unchecked_handlers(harness.used_handlers | used_handlers())
        if missing:
            failures.append(
                'no value in Test.scala is an instance of: %s. Add one, and a check of '
                'what is shown for it' % ', '.join(missing))
    if process.GetState() == lldb.eStateExited and process.GetExitStatus() != 0:
        failures.append('the program exited with status %d' % process.GetExitStatus())
    return harness.passed, failures


FAULT_FUNCTION = 'lldb_fixture_unrelated_fault'


def run_fault_checks(debugger):
    '''The program crashes in unrelated_fault.c, reading the address 0 through
    a register that holds the address of the safepoint trap. The stop has to
    stay one: resumed, the program would only crash again.

    Checked twice, the second time as with a debugger that does not say
    which address a fault is at, where the script goes by the instruction.
    '''
    modules = formatter_modules()
    if not modules:
        return 0, ['ScalaNativeLLDBFormatter.py is not loaded']
    target = debugger.GetSelectedTarget()
    if not target.IsValid():
        return 0, ['no target']
    debugger.SetAsync(False)
    if target.BreakpointCreateByName(FAULT_FUNCTION).GetNumLocations() == 0:
        return 0, ['no location for the breakpoint at %s' % FAULT_FUNCTION]
    faults = (lldb.eStopReasonSignal, lldb.eStopReasonException)
    passed, failures = 0, []

    def expect(condition, message):
        if condition:
            return 1
        failures.append(message)
        print('[lldb-check] FAIL %s' % message)
        return 0

    for hidden in (False, True):
        name = 'unrelated fault%s' % (', address not reported' if hidden else '')
        launch_info = lldb.SBLaunchInfo(['unrelated-fault'])
        launch_info.SetWorkingDirectory(os.getcwd())
        error = lldb.SBError()
        process = target.Launch(launch_info, error)
        if not error.Success():
            return passed, failures + ['cannot launch the program: %s' % error.GetCString()]
        at_breakpoint = any(thread.GetStopReason() == lldb.eStopReasonBreakpoint
                            for thread in process)
        if not expect(at_breakpoint, '%s: %s was not reached' % (name, FAULT_FUNCTION)):
            process.Kill()
            continue
        trap = modules[0].safepoint_trap_address(process)
        if not expect(trap, '%s: the program has no safepoint trap, it has to be built '
                            'with trap-based yieldpoints' % name):
            process.Kill()
            continue
        passed += 1
        # For the program to have in a register when it faults
        variable = modules[0].find_symbol_address(target, 'lldb_fixture_trap_address')
        written = lldb.SBError()
        if variable is not None:
            size = process.GetAddressByteSize()
            process.WriteMemory(variable, trap.to_bytes(size, 'little'), written)
        if not expect(variable is not None and written.Success(),
                      '%s: cannot hand the address of the trap to the program' % name):
            process.Kill()
            continue
        if hidden:
            # LLDB loads the script anew at every launch: gone with the next one
            for module in modules:
                module._fault_address = lambda thread: None
        resumed = sum(module.safepoint_stops_resumed for module in modules)
        process.Continue()
        stopped = [thread for thread in process if thread.GetStopReason() in faults]
        state = process.GetState()
        if not expect(state == lldb.eStateStopped and len(stopped) == 1,
                      '%s: expected the program to stop for the fault, its state is %s' % (
                          name, debugger.StateAsCString(state))):
            if state == lldb.eStateStopped:
                process.Kill()
            continue
        passed += 1
        frame = stopped[0].GetFrameAtIndex(0)
        passed += expect(FAULT_FUNCTION in (frame.GetFunctionName() or ''),
                         '%s: stopped in %s' % (name, frame.GetFunctionName()))
        # What makes it look like a poll: the trap address is in a register
        registers = [register.GetValueAsUnsigned(0)
                     for register in frame.GetRegisters().GetValueAtIndex(0)]
        passed += expect(trap in registers,
                         '%s: no register holds the address of the trap' % name)
        passed += expect(not any(module.is_safepoint_fault(stopped[0], trap)
                                 for module in modules),
                         '%s: the fault is taken for a safepoint poll' % name)
        now = sum(module.safepoint_stops_resumed for module in modules)
        passed += expect(now == resumed, '%s: the program was resumed from %d stops' % (
            name, now - resumed))
        process.Kill()
    return passed, failures


def __lldb_init_module(debugger, internal_dict):
    try:
        if MODE == 'unrelated-fault':
            passed, failures = run_fault_checks(debugger)
        else:
            passed, failures = run_checks(debugger)
    except BaseException:
        # Also what is not an error, such as an exit: the checks did not end
        passed, failures = 0, ['exception:\n%s' % traceback.format_exc()]
    # First of all: LLDB may not get to show what is printed
    result = os.environ.get('LLDB_CHECKS_RESULT')
    if result:
        with open(result, 'w') as out:
            out.write('OK\n' if not failures else '\n'.join(failures) + '\n')
    print('[lldb-check] %d passed, %d failed' % (passed, len(failures)))
