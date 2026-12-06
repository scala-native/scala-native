# Checks what LLDB shows for the program in src/main/scala/Test.scala when
# ScalaNativeLLDBFormatter.py is loaded. Run by the `lldbCheck` task:
#
#   lldb --batch -o "command script import ScalaNativeLLDBFormatter.py" \
#                -o "command script import lldb_checks.py" <binary>
#
# The outcome is written to the file named by LLDB_CHECKS_RESULT: `OK`, or the
# list of failed checks.

import os
import traceback

import lldb

# Binary version of Scala the program was built with. The collections of
# Scala 2.12 are laid out differently and are shown as plain objects.
SCALA = os.environ.get('LLDB_CHECKS_SCALA', '3')
MODERN_COLLECTIONS = SCALA != '2.12'


class Checks(object):
    '''Assertions about the variables of a stopped frame.'''

    def __init__(self, name, frame, failures):
        self.name = name
        self.frame = frame
        self.failures = failures
        self.passed = 0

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
        if value is None:
            return
        actual = self.shown(value)
        if actual != expected:
            self.fail('%s: expected %r, got %r' % (path, expected, actual))
        else:
            self.passed += 1

    def expect_contains(self, path, fragment):
        value = self.lookup(path)
        if value is None:
            return
        actual = self.shown(value) or ''
        if fragment not in actual:
            self.fail('%s: expected %r in %r' % (path, fragment, actual))
        else:
            self.passed += 1

    def expect_type(self, path, expected):
        value = self.lookup(path)
        if value is None:
            return
        actual = value.GetTypeName()
        if actual != expected:
            self.fail('%s: expected type %r, got %r' % (path, expected, actual))
        else:
            self.passed += 1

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
        if actual != expected:
            self.fail('%s: expected children %r, got %r' % (path, expected, actual))
        else:
            self.passed += 1

    def expect_unique(self, name):
        '''One variable of that name is visible in the frame.'''
        variables = self.frame.GetVariables(True, True, False, True)
        count = sum(1 for index in range(variables.GetSize())
                    if variables.GetValueAtIndex(index).GetName() == name)
        if count != 1:
            self.fail('%s: expected one variable of that name, found %d' % (name, count))
        else:
            self.passed += 1

    def expect_child_count(self, path, expected):
        value = self.lookup(path)
        if value is None:
            return
        actual = value.GetNumChildren()
        if actual != expected:
            self.fail('%s: expected %d children, got %d' % (path, expected, actual))
        else:
            self.passed += 1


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


# Checks by the name of the `// break: <name>` line they run at.
CHECKS = [
    ('primitives', check_primitives),
    ('objects', check_objects),
    ('collections', check_collections),
]


def run_checks(debugger):
    failures = []
    passed = 0
    target = debugger.GetSelectedTarget()
    if not target.IsValid():
        return 0, ['no target']
    debugger.SetAsync(False)

    source = lldb.SBFileSpec('Test.scala')
    checks_by_breakpoint = {}
    for name, check in CHECKS:
        breakpoint = target.BreakpointCreateBySourceRegex('// break: %s' % name, source)
        if breakpoint.GetNumLocations() == 0:
            failures.append('%s: no location for the breakpoint' % name)
        checks_by_breakpoint[breakpoint.GetID()] = (name, check)

    launch_info = lldb.SBLaunchInfo(None)
    launch_info.SetWorkingDirectory(os.getcwd())
    error = lldb.SBError()
    process = target.Launch(launch_info, error)
    if not error.Success():
        return passed, failures + ['cannot launch the program: %s' % error.GetCString()]

    visited = set()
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
        name, check = checks_by_breakpoint.get(
            thread.GetStopReasonDataAtIndex(0), (None, None))
        if check is not None:
            process.SetSelectedThread(thread)
            checks = Checks(name, thread.GetFrameAtIndex(0), failures)
            try:
                check(checks)
            except Exception:
                checks.fail('exception:\n%s' % traceback.format_exc())
            passed += checks.passed
            visited.add(name)
        process.Continue()

    for name, _ in CHECKS:
        if name not in visited:
            failures.append('%s: breakpoint was not reached' % name)
    if process.GetState() == lldb.eStateExited and process.GetExitStatus() != 0:
        failures.append('the program exited with status %d' % process.GetExitStatus())
    return passed, failures


def __lldb_init_module(debugger, internal_dict):
    try:
        passed, failures = run_checks(debugger)
    except Exception:
        passed, failures = 0, ['exception:\n%s' % traceback.format_exc()]
    print('[lldb-check] %d passed, %d failed' % (passed, len(failures)))
    result = os.environ.get('LLDB_CHECKS_RESULT')
    if result:
        with open(result, 'w') as out:
            out.write('OK\n' if not failures else '\n'.join(failures) + '\n')
