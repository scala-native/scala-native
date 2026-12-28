# LLDB support for programs built with Scala Native.
#
# Usage, from the LLDB console or from ~/.lldbinit:
#
#     command script import /path/to/ScalaNativeLLDBFormatter.py
#
# The program has to be built with debug metadata:
#
#     nativeConfig ~= { _.withSourceLevelDebuggingConfig(_.enableAll) }
#
# Scala objects are shown by their runtime class, whatever the static type of
# the variable or field that refers to them: a value typed `java.lang.Object`
# or as a trait is displayed, and can be expanded, as the object it points to.
# Strings, boxed primitives, options, tuples, case classes, arrays and the
# common Scala and Java collections have dedicated summaries and children.
#
# `frame variable -R` shows the raw value, without any of the above.
#
# Backtraces and the thread list show Scala names instead of mangled symbols,
# `step` does not enter the runtime, and the faults that the GC uses to stop
# threads at a safepoint do not stop the debugger. A virtual thread that is
# not mounted, like any suspended continuation, is listed as a thread of its
# own. The `sn` command adds:
#
#     sn bt                 backtrace without the frames of the runtime
#     sn break Foo.bar      breakpoint on a method by its Scala name
#     sn catch [Class]      stop when an exception is thrown
#     sn print a.b(2).c     follow fields and elements as written in Scala
#     sn threads            Java threads: state, what each waits for, deadlocks
#     sn vthreads           virtual threads and other suspended continuations
#     sn monitors           who waits for which monitor, and who holds it
#     sn gc                 heap and threads as the garbage collector sees them
#     sn obj <address>      class, size, monitor and fields of an object
#     sn help               the full list

import itertools
import logging
import os
import re
import struct

import lldb

log = logging.getLogger(__name__)

MODULE = __name__

# Values of java.lang.String.coder
STRING_CODER_LATIN1 = 0
STRING_CODER_UTF16 = 1

# Limits that keep summaries short and the debugger responsive.
MAX_STRING_LENGTH = 1024
MAX_SUMMARY_LENGTH = 160
MAX_SUMMARY_ELEMENTS = 10
MAX_SUMMARY_FIELDS = 8
MAX_SUMMARY_DEPTH = 3
MAX_CHILDREN = 10000


# ----- Names -----

_ENCODED_OPERATORS = (
    ('$tilde', '~'), ('$eq', '='), ('$less', '<'), ('$greater', '>'),
    ('$bang', '!'), ('$hash', '#'), ('$percent', '%'), ('$up', '^'),
    ('$amp', '&'), ('$bar', '|'), ('$times', '*'), ('$div', '/'),
    ('$plus', '+'), ('$minus', '-'), ('$colon', ':'), ('$bslash', '\\'),
    ('$qmark', '?'), ('$at', '@'),
)


def decode_name(name):
    '''Decodes the operator characters of a Scala identifier.'''
    if '$' in name:
        for encoded, char in _ENCODED_OPERATORS:
            name = name.replace(encoded, char)
    return name


def simple_class_name(name):
    '''The name of a class as written in the sources, without its package.'''
    simple = decode_name(name.rsplit('.', 1)[-1])
    # A module class is named after its object
    if len(simple) > 1 and simple.endswith('$') and not simple.endswith('$$'):
        simple = simple[:-1]
    return simple or name


def short_field_name(name):
    '''Private fields accessed from other classes are named `pkg$Class$$name`.'''
    if '$$' in name:
        short = name.rsplit('$$', 1)[1]
        if short:
            return short
    return name


# ----- Name demangling -----
# Port of nir.Unmangle, see docs/contrib/mangling.md.


class DemangleError(Exception):
    pass


class Demangled(object):
    '''A demangled Scala Native symbol.

    kind: 'method', 'ctor', 'clinit', 'field', 'extern', 'generated', 'proxy',
          'duplicate' or 'top'
    owner: fully qualified name of the class, None for extern symbols
    name: member name, None for top-level names
    params, result: rendered types of a method, None when not a method
    '''

    def __init__(self, kind, owner, name=None, params=None, result=None):
        self.kind = kind
        self.owner = owner
        self.name = name
        self.params = params
        self.result = result

    @property
    def qualified_name(self):
        if self.kind == 'extern' or self.owner is None:
            return self.name
        if self.name is None:
            return self.owner
        return '%s.%s' % (self.owner, self.name)

    def signature(self, short_types=True):
        if self.params is None:
            return self.qualified_name
        params = [short_type_name(p) if short_types else p for p in self.params]
        text = '%s(%s)' % (self.qualified_name, ', '.join(params))
        if self.result is not None and self.kind != 'ctor':
            result = short_type_name(self.result) if short_types else self.result
            text += ': ' + result
        return text


_PRIMITIVE_TYPES = {
    'v': '...', 'z': 'Boolean', 'c': 'Char', 'b': 'Byte', 's': 'Short',
    'i': 'Int', 'j': 'Long', 'w': 'Size', 'f': 'Float', 'd': 'Double',
    'u': 'Unit', 'l': 'Null', 'n': 'Nothing',
}


def short_type_name(name):
    '''Drops the packages of every class name in a rendered type.'''
    out = []
    token = ''
    for ch in name:
        if ch in '[],() ':
            out.append(token.rsplit('.', 1)[-1])
            out.append(ch)
            token = ''
        else:
            token += ch
    out.append(token.rsplit('.', 1)[-1])
    return ''.join(out)


class _Demangler(object):
    def __init__(self, text):
        self.s = text
        self.pos = 0

    def error(self, msg):
        raise DemangleError('at %d: %s in %r' % (self.pos, msg, self.s))

    def peek(self):
        if self.pos >= len(self.s):
            self.error('unexpected end')
        return self.s[self.pos]

    def read(self):
        ch = self.peek()
        self.pos += 1
        return ch

    def accept(self, expected):
        if self.read() != expected:
            self.pos -= 1
            self.error('expected %r' % expected)

    def at_end(self):
        return self.pos >= len(self.s)

    def read_number(self):
        start = self.pos
        while self.pos < len(self.s) and self.s[self.pos].isdigit():
            self.pos += 1
        if start == self.pos:
            self.error('expected a number')
        return int(self.s[start:self.pos])

    def read_ident(self):
        length = self.read_number()
        if self.pos < len(self.s) and self.s[self.pos] == '-':
            self.pos += 1
        start = self.pos
        self.pos += length
        if self.pos > len(self.s):
            self.error('identifier is too long')
        return self.s[start:self.pos]

    def read_types(self):
        types = []
        while self.peek() != 'E':
            types.append(self.read_type())
        self.pos += 1
        return types

    def read_type(self):
        ch = self.peek()
        if ch == 'R':
            self.pos += 1
            if self.peek() == '_':
                self.pos += 1
                return 'Ptr'
            types = self.read_types()
            return 'CFuncPtr[%s]' % ', '.join(types)
        if ch == 'A':
            self.pos += 1
            elem = self.read_type()
            if self.peek() == '_':
                self.pos += 1
                return 'Array[%s]' % elem
            size = self.read_number()
            self.accept('_')
            return 'CArray[%s, %d]' % (elem, size)
        if ch == 'V':
            self.pos += 1
            lane = self.read_type()
            lanes = self.read_number()
            self.accept('_')
            return '<%d x %s>' % (lanes, lane)
        if ch == 'S':
            self.pos += 1
            return 'CStruct[%s]' % ', '.join(self.read_types())
        if ch == 'L':
            self.pos += 1
            return self.read_type()
        if ch == 'X':
            self.pos += 1
            return self.read_ident()
        if ch.isdigit():
            return self.read_ident()
        if ch in _PRIMITIVE_TYPES:
            self.pos += 1
            return _PRIMITIVE_TYPES[ch]
        self.error('expected a type')

    def read_scope(self):
        ch = self.read()
        if ch in 'Pp':
            self.read_global()
        elif ch not in 'Oo':
            self.pos -= 1
            self.error('expected a scope')

    def read_sig(self, owner):
        ch = self.read()
        if ch == 'F':
            name = self.read_ident()
            self.read_scope()
            return Demangled('field', owner, name)
        if ch == 'R':
            return Demangled('ctor', owner, '<init>', self.read_types())
        if ch == 'I':
            return Demangled('clinit', owner, '<clinit>')
        if ch == 'D':
            name = self.read_ident()
            types = self.read_types()
            self.read_scope()
            return Demangled('method', owner, name, types[:-1], types[-1] if types else None)
        if ch == 'P':
            name = self.read_ident()
            types = self.read_types()
            return Demangled('proxy', owner, name, types[:-1], types[-1] if types else None)
        if ch == 'C':
            return Demangled('extern', owner, self.read_ident())
        if ch == 'G':
            return Demangled('generated', owner, '<%s>' % self.read_ident())
        if ch == 'K':
            of = self.read_sig(owner)
            types = self.read_types()
            return Demangled('duplicate', owner, of.name, types[:-1], types[-1] if types else None)
        self.pos -= 1
        self.error('expected a signature')

    def read_global(self):
        ch = self.read()
        if ch == 'T':
            return Demangled('top', self.read_ident())
        if ch == 'M':
            return self.read_sig(self.read_ident())
        self.pos -= 1
        self.error('expected a global')


def mangled_body(symbol):
    '''The part of a symbol after `_S`, or None when it is not a Scala Native name.'''
    if not symbol:
        return None
    stripped = symbol.lstrip('_')
    if len(stripped) == len(symbol) or not stripped.startswith('S'):
        return None
    if len(stripped) < 2 or stripped[1] not in 'MT':
        return None
    return stripped[1:]


_demangle_cache = {}


def demangle(symbol):
    '''Demangles a symbol name, returns None when it is not a Scala Native name.'''
    try:
        return _demangle_cache[symbol]
    except KeyError:
        pass
    result = None
    body = mangled_body(symbol)
    if body is not None:
        try:
            parser = _Demangler(body)
            result = parser.read_global()
            if not parser.at_end():
                result = None
        except (DemangleError, IndexError, ValueError):
            result = None
    if len(_demangle_cache) > 50000:
        _demangle_cache.clear()
    _demangle_cache[symbol] = result
    return result


def mangle_ident(name):
    sep = '-' if name[:1].isdigit() or name[:1] == '-' else ''
    return '%d%s%s' % (len(name), sep, name)


# ----- Values -----

def quote_string(text):
    out = ['"']
    for ch in text:
        if ch == '"':
            out.append('\\"')
        elif ch == '\\':
            out.append('\\\\')
        elif ch == '\n':
            out.append('\\n')
        elif ch == '\r':
            out.append('\\r')
        elif ch == '\t':
            out.append('\\t')
        elif ord(ch) < 0x20:
            out.append('\\u%04x' % ord(ch))
        else:
            out.append(ch)
    out.append('"')
    return ''.join(out)


def quote_char(code):
    if code == 0x27:
        return "'\\''"
    if code == 0x5c:
        return "'\\\\'"
    if code == 0x0a:
        return "'\\n'"
    if code == 0x09:
        return "'\\t'"
    if code < 0x20 or 0xd800 <= code <= 0xdfff or code == 0x7f:
        return "'\\u%04x'" % code
    return "'%s'" % chr(code)


def format_float(value, single):
    if value != value:
        return 'NaN'
    if value in (float('inf'), float('-inf')):
        return 'Infinity' if value > 0 else '-Infinity'
    if not single:
        return repr(value)
    # The shortest decimal that reads back as the same 32-bit value
    for precision in range(1, 10):
        text = '%.*g' % (precision, value)
        if struct.unpack('<f', struct.pack('<f', float(text)))[0] == value:
            break
    if 'e' not in text and '.' not in text:
        text += '.0'
    return text


# Primitive kinds, by the name the toolchain gives them in array types.
_PRIMITIVE_FORMATS = {
    'bool': ('<?', 1), 'char': ('<H', 2), 'byte': ('<b', 1), 'short': ('<h', 2),
    'int': ('<i', 4), 'long': ('<q', 8), 'float': ('<f', 4), 'double': ('<d', 8),
}


def format_primitive(kind, data):
    fmt, size = _PRIMITIVE_FORMATS[kind]
    if data is None or len(data) < size:
        return '<unavailable>'
    value = struct.unpack(fmt, data[:size])[0]
    if kind == 'bool':
        return 'true' if value else 'false'
    if kind == 'char':
        return quote_char(value)
    if kind == 'float':
        return format_float(value, single=True)
    if kind == 'double':
        return format_float(value, single=False)
    return str(value)


def primitive_kind(sbtype):
    '''The primitive kind of a debugger type, None when it is not a Scala primitive.'''
    basic = sbtype.GetCanonicalType().GetBasicType()
    size = sbtype.GetByteSize()
    if basic == lldb.eBasicTypeBool:
        return 'bool'
    if basic == lldb.eBasicTypeChar16:
        return 'char'
    if basic == lldb.eBasicTypeFloat:
        return 'float'
    if basic == lldb.eBasicTypeDouble:
        return 'double'
    if basic in (lldb.eBasicTypeChar, lldb.eBasicTypeSignedChar, lldb.eBasicTypeShort,
                 lldb.eBasicTypeInt, lldb.eBasicTypeLong, lldb.eBasicTypeLongLong):
        return {1: 'byte', 2: 'short', 4: 'int', 8: 'long'}.get(size)
    return None


class SummaryBuilder(object):
    '''Joins the summaries of elements until the summary gets too long.'''

    def __init__(self, prefix, limit=MAX_SUMMARY_ELEMENTS):
        self.prefix = prefix
        self.limit = limit
        self.parts = []
        self.length = len(prefix)
        self.full = False

    def add(self, text):
        '''Returns False once nothing more fits.'''
        if self.full:
            return False
        if len(self.parts) >= self.limit or self.length + len(text) > MAX_SUMMARY_LENGTH:
            self.full = True
            return False
        self.parts.append(text)
        self.length += len(text) + 2
        return True

    def result(self, total=None):
        '''`total` is the number of elements, when known.'''
        parts = list(self.parts)
        if total is not None and total > len(parts):
            parts.append('... %d more' % (total - len(parts)))
        elif total is None and self.full:
            parts.append('...')
        return self.prefix + ', '.join(parts) + ')'


# ----- Runtime model -----

OBJECT_HEADER = 'scala.scalanative.runtime.ObjectHeader'
ARRAY_HEADER = 'scala.scalanative.runtime.ArrayHeader'
CLASS_RTTI_SYMBOL = '_SM15java.lang.ClassG4type'
# Programs with this symbol keep a class reference in the upper half of the
# first header word: the offset from the symbol to the runtime type information
CLASS_BASE_SYMBOL = '__scalanative_class_base'
CLASS_REFERENCE_SHIFT = 32

# Array classes of older runtimes and blobs: kind of the elements, as named in
# `scala.Array[kind]`.
_ARRAY_CLASSES = {
    'scala.scalanative.runtime.BooleanArray': 'bool',
    'scala.scalanative.runtime.CharArray': 'char',
    'scala.scalanative.runtime.ByteArray': 'byte',
    'scala.scalanative.runtime.ShortArray': 'short',
    'scala.scalanative.runtime.IntArray': 'int',
    'scala.scalanative.runtime.LongArray': 'long',
    'scala.scalanative.runtime.FloatArray': 'float',
    'scala.scalanative.runtime.DoubleArray': 'double',
    'scala.scalanative.runtime.ObjectArray': 'java.lang.Object',
    'scala.scalanative.runtime.BlobArray': 'byte',
}
# The same by the code of the elements in names like `[I`
_ARRAY_CODES = {
    'Z': 'bool', 'C': 'char', 'B': 'byte', 'S': 'short',
    'I': 'int', 'J': 'long', 'F': 'float', 'D': 'double',
}


def array_class_kind(name):
    '''Kind of the elements of an array class, None for other classes.'''
    if name.startswith('['):
        return _ARRAY_CODES.get(name[1:], 'java.lang.Object')
    return _ARRAY_CLASSES.get(name)


_BASIC_TYPES = {
    'bool': lldb.eBasicTypeBool, 'char': lldb.eBasicTypeChar16,
    'byte': lldb.eBasicTypeSignedChar, 'short': lldb.eBasicTypeShort,
    'int': lldb.eBasicTypeInt, 'long': lldb.eBasicTypeLongLong,
    'float': lldb.eBasicTypeFloat, 'double': lldb.eBasicTypeDouble,
}


class Field(object):
    __slots__ = ('name', 'type', 'offset', 'owner')

    def __init__(self, name, sbtype, offset, owner):
        self.name = name
        self.type = sbtype
        self.offset = offset
        self.owner = owner


class Slot(object):
    '''A named location in the memory of the process, shown as a child value.'''
    __slots__ = ('name', 'addr', 'type', 'format')

    def __init__(self, name, addr, sbtype, fmt=None):
        self.name = name
        self.addr = addr
        self.type = sbtype
        self.format = fmt


class ClassInfo(object):
    '''What is known about a runtime class: its name and the layout of its instances.'''

    def __init__(self, rt, rtti, name):
        self.rt = rt
        self.rtti = rtti
        self.name = name
        self.array_kind = array_class_kind(name)
        self.simple_name = 'Array' if self.array_kind is not None else simple_class_name(name)
        self.fields = []
        self.by_name = {}
        # This class, its superclasses and the traits they implement
        self.ancestors = [name]
        self.type = None
        self._resolve_type()
        self.is_product = 'scala.Product' in self.ancestors
        self.handler = find_handler(self)

    def _resolve_type(self):
        rt = self.rt
        if self.array_kind is not None:
            self.type = rt.find_type('scala.Array[%s]' % self.array_kind)
            return
        sbtype = rt.find_type(self.name)
        if sbtype is None:
            # The class has no debug metadata of its own: its instances are
            # shown as instances of the closest superclass that has.
            for parent in reversed(rt.superclasses(self.rtti)):
                parent_name = rt.class_name(parent)
                if parent_name:
                    self.ancestors.append(parent_name)
                    sbtype = sbtype or rt.find_type(parent_name)
        if sbtype is None:
            return
        self.type = sbtype
        self._collect(sbtype, set())

    def _collect(self, sbtype, seen):
        name = sbtype.GetName()
        if name in seen or name in (OBJECT_HEADER, ARRAY_HEADER):
            return
        seen.add(name)
        if name not in self.ancestors:
            self.ancestors.append(name)
        for i in range(sbtype.GetNumberOfDirectBaseClasses()):
            self._collect(sbtype.GetDirectBaseClassAtIndex(i).GetType(), seen)
        for i in range(sbtype.GetNumberOfFields()):
            member = sbtype.GetFieldAtIndex(i)
            full_name = member.GetName()
            if not full_name:
                continue
            short = short_field_name(full_name)
            if short in self.by_name:
                short = full_name
            field = Field(short, member.GetType(), member.GetOffsetInBytes(), name)
            self.fields.append(field)
            self.by_name[short] = field
            self.by_name.setdefault(full_name, field)


class Obj(object):
    '''An object in the memory of the debugged process.'''
    __slots__ = ('rt', 'addr', 'info')

    def __init__(self, rt, addr, info):
        self.rt = rt
        self.addr = addr
        self.info = info

    def field(self, *names):
        for name in names:
            field = self.info.by_name.get(name)
            if field is not None:
                return field
        return None

    def has(self, name):
        return name in self.info.by_name

    def slot(self, *names):
        field = self.field(*names)
        if field is None:
            return None
        return Slot(field.name, self.addr + field.offset, field.type)

    def ptr(self, *names):
        '''The address stored in a reference field, 0 when null or missing.'''
        field = self.field(*names)
        if field is None:
            return 0
        return self.rt.read_ptr(self.addr + field.offset) or 0

    def obj(self, *names):
        return self.rt.object(self.ptr(*names))

    def string(self, *names):
        '''The contents of a `String` field, None when null, missing or unreadable.'''
        addr = self.ptr(*names)
        return self.rt.read_string(addr) if addr else None

    def int(self, *names):
        '''The value of an integer or boolean field, None when missing.'''
        field = self.field(*names)
        if field is None:
            return None
        return self.rt.read_int(self.addr + field.offset, field.type.GetByteSize())

    def summary_of(self, depth, *names):
        field = self.field(*names)
        if field is None:
            return '<unavailable>'
        return self.rt.slot_summary(self.addr + field.offset, field.type, depth)


class ArrayView(object):
    '''The elements of a Scala array.'''

    def __init__(self, rt, addr, info):
        self.rt = rt
        self.addr = addr
        self.kind = info.array_kind
        layout = rt.array_layout
        self.length = max(rt.read_int(addr + layout.length, 4) or 0, 0)
        self.stride = rt.read_int(addr + layout.stride, 4) or 0
        self.data = addr + layout.size
        self.is_object = self.kind == 'java.lang.Object'
        if self.is_object:
            self.stride = rt.ptr_size
        elif self.stride <= 0:
            self.stride = _PRIMITIVE_FORMATS[self.kind][1]
        self.elem_type = rt.array_elem_type(self.kind)

    def elem_addr(self, index):
        return self.data + index * self.stride

    def elem_ptr(self, index):
        return self.rt.read_ptr(self.elem_addr(index)) or 0

    def elem_summary(self, index, depth):
        addr = self.elem_addr(index)
        if self.is_object:
            return self.rt.summary(self.rt.read_ptr(addr) or 0, depth)
        return format_primitive(self.kind, self.rt.read_bytes(addr, self.stride))

    def slot(self, index):
        fmt = lldb.eFormatDecimal if self.kind == 'byte' else None
        return Slot('[%d]' % index, self.elem_addr(index), self.elem_type, fmt)

    def slots(self, count=None):
        '''The first `count` elements, all of them by default, one at a time.'''
        count = self.length if count is None else min(count, self.length)
        for index in range(min(count, MAX_CHILDREN)):
            yield self.slot(index)


class Layout(object):
    pass


class Runtime(object):
    '''Reads the objects of one debugged process.'''

    def __init__(self, target):
        self.target = target
        self.process = target.GetProcess()
        self.ptr_size = target.GetAddressByteSize()
        self.types = {}
        self.classes = {}
        self.class_names = {}
        self._class_rtti = None
        self._class_base = None
        # Suspended continuations by slot and capture number, see `Continuation`
        self.continuations = {}
        self.valid = self._load_layouts()

    # --- debug metadata

    def find_type(self, name):
        try:
            return self.types[name]
        except KeyError:
            pass
        sbtype = self.target.FindFirstType(name)
        if not sbtype.IsValid():
            sbtype = None
        self.types[name] = sbtype
        return sbtype

    @staticmethod
    def _offsets(sbtype, layout, names):
        for i in range(sbtype.GetNumberOfFields()):
            member = sbtype.GetFieldAtIndex(i)
            if member.GetName() in names:
                setattr(layout, names[member.GetName()], member.GetOffsetInBytes())

    def _load_layouts(self):
        class_type = self.find_type('java.lang.Class')
        string_type = self.find_type('java.lang.String')
        if class_type is None or string_type is None:
            return False
        header = self.find_type(OBJECT_HEADER)
        self.header_size = header.GetByteSize() if header else self.ptr_size
        self.header_layout = layout = Layout()
        layout.lock_word = None
        if header is not None:
            self._offsets(header, layout, {'lockWord': 'lock_word'})

        self.class_layout = layout = Layout()
        layout.name = layout.lineage = layout.superclass_count = layout.size = None
        self._offsets(class_type, layout, {
            'name': 'name', 'className': 'name', 'lineage': 'lineage',
            'superclassCount': 'superclass_count', 'size': 'size'})

        self.string_layout = layout = Layout()
        layout.value = layout.offset = layout.count = layout.coder = None
        self._offsets(string_type, layout, {'value': 'value', 'offset': 'offset',
                                            'count': 'count', 'coder': 'coder'})

        self.array_layout = layout = Layout()
        layout.length = self.header_size
        layout.stride = self.header_size + 4
        # Elements are 8-byte aligned
        layout.size = (self.header_size + 8 + 7) & ~7
        array_header = self.find_type(ARRAY_HEADER)
        if array_header is not None:
            self._offsets(array_header, layout, {'length': 'length', 'stride': 'stride'})
            layout.size = array_header.GetByteSize()

        object_type = self.find_type('java.lang.Object')
        self.object_ptr_type = object_type.GetPointerType() if object_type else None
        return (self.class_layout.name is not None and
                self.string_layout.value is not None and
                self.string_layout.count is not None)

    def array_elem_type(self, kind):
        if kind == 'java.lang.Object':
            return self.object_ptr_type
        array_type = self.find_type('scala.Array[%s]' % kind)
        if array_type is not None:
            for i in range(array_type.GetNumberOfFields()):
                member = array_type.GetFieldAtIndex(i)
                if member.GetName() == 'values':
                    elem = member.GetType().GetArrayElementType()
                    if elem.IsValid():
                        return elem
        return self.target.GetBasicType(_BASIC_TYPES[kind])

    # --- memory

    def read_ptr(self, addr):
        error = lldb.SBError()
        value = self.process.ReadPointerFromMemory(addr, error)
        return value if error.Success() else None

    def read_bytes(self, addr, size):
        if size <= 0:
            return b''
        error = lldb.SBError()
        data = self.process.ReadMemory(addr, size, error)
        return data if error.Success() else None

    def read_int(self, addr, size, signed=True):
        data = self.read_bytes(addr, size)
        if data is None or len(data) != size:
            return None
        return int.from_bytes(data, 'little', signed=signed)

    # --- classes

    @property
    def class_rtti(self):
        '''Address of the runtime type information of `java.lang.Class` itself.'''
        if not self._class_rtti:
            # Unknown until the program is loaded
            self._class_rtti = find_symbol_address(self.target, CLASS_RTTI_SYMBOL) or 0
        return self._class_rtti

    @property
    def class_base(self):
        '''Address that class references are relative to, 0 if objects hold a class pointer.'''
        if self._class_base is None:
            base = 0
            if self.ptr_size == 8:
                base = find_symbol_address(self.target, CLASS_BASE_SYMBOL)
                if base is None and self.class_rtti == 0:
                    # Unknown until the program is loaded
                    return 0
            self._class_base = base or 0
        return self._class_base

    def read_rtti(self, addr):
        '''Runtime type information of the class of the object at an address.'''
        base = self.class_base
        if not base:
            return self.read_ptr(addr)
        word = self.read_int(addr, 8)
        if not word:
            return word
        return base + (word >> CLASS_REFERENCE_SHIFT)

    def is_rtti(self, addr):
        '''Every runtime type information is an instance of `java.lang.Class`.'''
        cls = self.read_rtti(addr)
        if not cls:
            return False
        expected = self.class_rtti
        if expected:
            return cls == expected
        return self.read_rtti(cls) == cls

    def class_name(self, rtti):
        try:
            return self.class_names[rtti]
        except KeyError:
            pass
        name = None
        name_ptr = self.read_ptr(rtti + self.class_layout.name)
        if name_ptr:
            name = self.read_string(name_ptr, 512)
        self.class_names[rtti] = name
        return name

    def superclasses(self, rtti):
        '''Runtime type information of the superclasses, from the root.'''
        layout = self.class_layout
        if layout.lineage is None or layout.superclass_count is None:
            return []
        count = self.read_int(rtti + layout.superclass_count, 4) or 0
        result = []
        # Chunks of 9 pointers, the last one pointing to the next chunk
        chunk = rtti + layout.lineage
        while count > 0 and chunk and len(result) < 256:
            for i in range(min(count, 8)):
                parent = self.read_ptr(chunk + i * self.ptr_size)
                if not parent:
                    return result
                result.append(parent)
            count -= 8
            chunk = self.read_ptr(chunk + 8 * self.ptr_size) if count > 0 else 0
        return result

    def class_info(self, rtti):
        info = self.classes.get(rtti)
        if info is None:
            if not self.is_rtti(rtti):
                return None
            name = self.class_name(rtti)
            if not name:
                return None
            info = self.classes[rtti] = ClassInfo(self, rtti, name)
        return info

    # --- objects

    def object(self, addr):
        '''The object at an address, None when there is none.'''
        if not addr or addr % self.ptr_size != 0:
            return None
        rtti = self.read_rtti(addr)
        if not rtti:
            return None
        info = self.class_info(rtti)
        if info is None:
            return None
        return Obj(self, addr, info)

    def array(self, addr):
        obj = addr if isinstance(addr, Obj) else self.object(addr)
        if obj is None or obj.info.array_kind is None:
            return None
        return ArrayView(self, obj.addr, obj.info)

    def read_string(self, addr, limit=MAX_STRING_LENGTH):
        '''The contents of a `java.lang.String`, None when unreadable.'''
        layout = self.string_layout
        value = self.read_ptr(addr + layout.value)
        count = self.read_int(addr + layout.count, 4)
        if value is None or count is None or count < 0:
            return None
        if not value or count == 0:
            return u''
        offset = self.read_int(addr + layout.offset, 4) if layout.offset is not None else 0
        # Compact strings: Latin1 stores one byte per char
        coder = self.read_int(addr + layout.coder, 1) if layout.coder is not None else STRING_CODER_UTF16
        if coder == STRING_CODER_LATIN1:
            return self.read_latin1(value + self.array_layout.size + (offset or 0), count, limit)
        return self.read_chars(value + self.array_layout.size + (offset or 0) * 2, count, limit)

    def read_latin1(self, addr, count, limit=MAX_STRING_LENGTH):
        '''`count` Latin1 characters, cut after `limit` of them; None when unreadable.'''
        data = self.read_bytes(addr, min(count, limit))
        if data is None:
            return None
        text = data.decode('latin-1')
        return text + u'...' if count > limit else text

    def read_chars(self, addr, count, limit=MAX_STRING_LENGTH):
        '''`count` UTF-16 characters, cut after `limit` of them; None when unreadable.'''
        data = self.read_bytes(addr, min(count, limit) * 2)
        if data is None:
            return None
        text = data.decode('utf-16-le', 'replace')
        return text + u'...' if count > limit else text

    # --- summaries

    def summary(self, addr, depth=0):
        '''The summary of the object an address refers to.'''
        if not addr:
            return 'null'
        obj = self.object(addr)
        if obj is None:
            return '0x%x' % addr
        if depth > MAX_SUMMARY_DEPTH and not obj.info.handler.compact:
            return obj.info.simple_name
        try:
            return obj.info.handler.summary(obj, depth)
        except Exception as e:  # a summary must never break the debugger
            log.exception('summary of %s failed: %s', obj.info.name, e)
            return obj.info.simple_name

    def is_reference_type(self, sbtype):
        if not sbtype.IsPointerType():
            return False
        return is_scala_class_type(sbtype.GetPointeeType())

    def slot_summary(self, addr, sbtype, depth=0):
        '''The summary of the value of the given type stored at an address.'''
        canonical = sbtype.GetCanonicalType()
        if canonical.IsPointerType():
            ptr = self.read_ptr(addr)
            if ptr is None:
                return '<unavailable>'
            if self.is_reference_type(canonical):
                return self.summary(ptr, depth)
            return '0x%x' % ptr
        kind = primitive_kind(canonical)
        if kind is not None:
            return format_primitive(kind, self.read_bytes(addr, canonical.GetByteSize()))
        return '{...}'


_runtimes = {}


def runtime_for(target):
    '''The runtime model of a target, None when it is not a Scala Native program.'''
    if target is None or not target.IsValid():
        return None
    process = target.GetProcess()
    if process is None or not process.IsValid():
        return None
    key = (target.GetExecutable().fullpath, process.GetUniqueID())
    rt = _runtimes.get(key)
    if rt is None:
        # Those of the processes that are gone hold on to their targets
        for stale in [k for k, r in _runtimes.items() if not r.process.IsValid()]:
            del _runtimes[stale]
        rt = _runtimes[key] = Runtime(target)
    return rt if rt.valid else None


# ----- Class handlers -----
# A handler knows how to summarize the instances of a class and which
# children to show for them.


class ObjectHandler(object):
    '''Any object: its class and its fields.'''

    # Fields the instances must have for the handler to apply. The layout of
    # library classes differs between versions of Scala: a class that does not
    # look as expected is shown as a plain object.
    requires = ()
    # Whether a summary is short whatever the object holds: it is then given
    # in full at any depth, where others are cut down to the name of the class.
    compact = False

    def accepts(self, info):
        return all(any(name in info.by_name for name in names) for names in self.requires)

    def summary(self, obj, depth):
        info = obj.info
        if not info.fields:
            return info.simple_name
        positional = info.is_product
        builder = SummaryBuilder(info.simple_name + '(', limit=MAX_SUMMARY_FIELDS)
        for field in info.fields:
            value = obj.rt.slot_summary(obj.addr + field.offset, field.type, depth + 1)
            if not builder.add(value if positional else '%s = %s' % (field.name, value)):
                break
        return builder.result()

    def children(self, obj):
        '''The slots to show as children, possibly one at a time.'''
        return [Slot(f.name, obj.addr + f.offset, f.type) for f in obj.info.fields]

    def has_children(self, obj):
        return len(obj.info.fields) > 0


class LeafHandler(ObjectHandler):
    '''Objects fully described by their summary.'''
    compact = True

    def children(self, obj):
        return []

    def has_children(self, obj):
        return False


class StringHandler(LeafHandler):
    requires = (('value',), ('count',))

    def summary(self, obj, depth):
        text = obj.rt.read_string(obj.addr)
        return quote_string(text) if text is not None else '<unavailable>'


class StringBuilderHandler(LeafHandler):
    def summary(self, obj, depth):
        rt = obj.rt
        target = obj
        if not obj.has('value'):
            # scala.collection.mutable.StringBuilder wraps the Java one
            target = obj.obj('underlying')
            if target is None:
                return obj.info.simple_name
        value = rt.array(target.ptr('value'))
        count = target.int('count') or 0
        text = None
        if value is not None:
            # Compact builders hold a byte[] until the first char above 0xFF
            read = rt.read_latin1 if value.kind == 'byte' else rt.read_chars
            text = read(value.data, min(count, value.length))
        return '%s(%s)' % (obj.info.simple_name, quote_string(text or u''))


class BoxHandler(LeafHandler):
    '''java.lang.Integer and the other boxed primitives.'''
    requires = (('_value', 'value'),)

    def summary(self, obj, depth):
        return obj.summary_of(depth, '_value', 'value')


class UnsignedHandler(LeafHandler):
    '''scala.scalanative.unsigned.UInt and its siblings.'''
    requires = (('underlyingValue', 'underlying', 'rawSize'),)

    def summary(self, obj, depth):
        field = obj.field('underlyingValue', 'underlying', 'rawSize')
        size = field.type.GetByteSize()
        value = obj.rt.read_int(obj.addr + field.offset, size, signed=False)
        return '<unavailable>' if value is None else str(value)


class UnitHandler(LeafHandler):
    def summary(self, obj, depth):
        return '()'


class ClassHandler(ObjectHandler):
    compact = True

    def summary(self, obj, depth):
        name = obj.rt.class_name(obj.addr)
        return 'class %s' % name if name else 'class'


class ThrowableHandler(ObjectHandler):
    def summary(self, obj, depth):
        if not obj.ptr('s'):
            return obj.info.name
        return '%s: %s' % (obj.info.name, obj.string('s') or '')


class ThreadHandler(ObjectHandler):
    requires = (('name',), ('tid',))

    def summary(self, obj, depth):
        name = obj.string('name')
        return 'Thread(%s, #%s)' % (
            'null' if name is None else quote_string(name), obj.int('tid'))


class EnumHandler(ObjectHandler):
    '''java.lang.Enum, also the base of Scala 3 enums compiled as Java enums.'''
    compact = True

    def summary(self, obj, depth):
        return obj.string('_name') or obj.info.simple_name


class OptionHandler(ObjectHandler):
    def summary(self, obj, depth):
        if not obj.has('value'):
            return 'None'
        return 'Some(%s)' % obj.summary_of(depth + 1, 'value')


class TupleHandler(ObjectHandler):
    def _fields(self, obj):
        fields = []
        index = 1
        while True:
            name = '_%d' % index
            generic = obj.field(name)
            if generic is None:
                break
            # A specialized tuple keeps its value in a primitive field
            specialized = [f for f in obj.info.fields
                           if f.name.startswith(name + '$mc') and f.owner == obj.info.name]
            fields.append((name, specialized[0] if specialized else generic))
            index += 1
        return fields

    def summary(self, obj, depth):
        builder = SummaryBuilder('(', limit=22)
        for _, field in self._fields(obj):
            if not builder.add(obj.rt.slot_summary(obj.addr + field.offset, field.type, depth + 1)):
                break
        return builder.result()

    def children(self, obj):
        return [Slot(name, obj.addr + f.offset, f.type) for name, f in self._fields(obj)]


class CollectionHandler(ObjectHandler):
    '''Collections: the summary lists the first items, each item is a child.

    Subclasses yield the items, one at a time: only as many as are shown get
    read from the program. `size` returns their number when it is known
    without walking the collection.
    '''
    name = None

    def items(self, obj):
        return iter(())

    def size(self, obj):
        return None

    def render(self, rt, item, depth):
        '''An item, as part of the summary.'''
        raise NotImplementedError

    def child(self, rt, index, item):
        '''The slot to show for an item.'''
        raise NotImplementedError

    def summary(self, obj, depth):
        builder = SummaryBuilder(self.name + '(')
        complete = True
        for item in self.items(obj):
            if not builder.add(self.render(obj.rt, item, depth + 1)):
                complete = False
                break
        return builder.result(None if complete else self.size(obj))

    def children(self, obj):
        for index, item in enumerate(self.items(obj)):
            if index >= MAX_CHILDREN:
                return
            yield self.child(obj.rt, index, item)

    def has_children(self, obj):
        for _ in self.items(obj):
            return True
        return False


class SequenceHandler(CollectionHandler):
    '''Collections of elements; an item is the slot of an element.'''

    def render(self, rt, slot, depth):
        return rt.slot_summary(slot.addr, slot.type, depth)

    def child(self, rt, index, slot):
        slot.name = '[%d]' % index
        return slot


class MapHandler(CollectionHandler):
    '''Collections of key -> value pairs; an item is the slots of the two.'''

    def render(self, rt, entry, depth):
        key, value = entry
        return '%s -> %s' % (rt.slot_summary(key.addr, key.type, depth),
                             rt.slot_summary(value.addr, value.type, depth))

    def child(self, rt, index, entry):
        key, value = entry
        value.name = '[%s]' % rt.slot_summary(key.addr, key.type, MAX_SUMMARY_DEPTH)
        return value

    def children(self, obj):
        # Keys of different classes can be shown alike, as the boxes of 1 and
        # of 1L are: a child is found by its name, which has to tell them apart
        seen = {}
        for slot in CollectionHandler.children(self, obj):
            count = seen[slot.name] = seen.get(slot.name, 0) + 1
            if count > 1:
                slot.name = '%s #%d]' % (slot.name[:-1], count)
            yield slot


class ArrayHandler(SequenceHandler):
    name = 'Array'

    def items(self, obj):
        array = obj.rt.array(obj)
        return array.slots() if array else iter(())

    def summary(self, obj, depth):
        array = obj.rt.array(obj)
        if array is None:
            return 'Array'
        builder = SummaryBuilder('Array(')
        for index in range(array.length):
            if not builder.add(array.elem_summary(index, depth + 1)):
                break
        return builder.result(array.length)

    def has_children(self, obj):
        array = obj.rt.array(obj)
        return array is not None and array.length > 0


class ArrayBackedHandler(SequenceHandler):
    '''Sequences that keep their elements in the first `size` slots of an array.'''

    def __init__(self, name, array_fields, size_fields=()):
        self.name = name
        self.array_fields = array_fields
        self.size_fields = size_fields
        self.requires = (array_fields,) + ((size_fields,) if size_fields else ())

    def _view(self, obj):
        array = obj.rt.array(obj.ptr(*self.array_fields))
        if array is None:
            return None, 0
        size = array.length
        if self.size_fields:
            size = min(max(obj.int(*self.size_fields) or 0, 0), size)
        return array, size

    def items(self, obj):
        array, size = self._view(obj)
        return array.slots(size) if array else iter(())

    def size(self, obj):
        return self._view(obj)[1]

    def has_children(self, obj):
        return self.size(obj) > 0


class ListHandler(SequenceHandler):
    '''scala.collection.immutable.List'''
    name = 'List'
    requires = (('head',), ('next', 'tl'))

    def items(self, obj):
        node = obj
        visited = 0
        while node is not None and visited < MAX_CHILDREN:
            head = node.slot('head')
            if head is None:
                return
            yield head
            node = node.obj('next', 'tl')
            visited += 1


class VectorHandler(SequenceHandler):
    '''scala.collection.immutable.Vector of Scala 2.13 and 3.'''
    name = 'Vector'
    requires = (('prefix1',),)

    def _arrays(self, obj):
        '''The arrays of elements, in order.'''
        rt = obj.rt
        prefix = rt.array(obj.ptr('prefix1'))
        if prefix is not None:
            yield prefix
        # Vector2: prefix1, data2 (an array of arrays), suffix1
        data2 = rt.array(obj.ptr('data2'))
        if data2 is not None:
            for i in range(data2.length):
                inner = rt.array(data2.elem_ptr(i))
                if inner is not None:
                    yield inner
        suffix = rt.array(obj.ptr('suffix1'))
        if suffix is not None:
            yield suffix

    def _is_deep(self, obj):
        # Vector3 and wider also keep prefix2, data3, ... which are not walked
        return obj.has('prefix2') or obj.has('data3')

    def items(self, obj):
        if self._is_deep(obj):
            return
        for array in self._arrays(obj):
            for slot in array.slots():
                yield slot

    def size(self, obj):
        if obj.has('length0'):
            return obj.int('length0')
        prefix = obj.rt.array(obj.ptr('prefix1'))
        return prefix.length if prefix else 0

    def summary(self, obj, depth):
        if self._is_deep(obj):
            return 'Vector(%d elements)' % (self.size(obj) or 0)
        return SequenceHandler.summary(self, obj, depth)


class SmallSetHandler(SequenceHandler):
    '''scala.collection.immutable.Set.Set1 to Set4'''
    name = 'Set'
    requires = (('elem1',),)

    def items(self, obj):
        for index in range(1, 5):
            slot = obj.slot('elem%d' % index)
            if slot is None:
                return
            yield slot


class SmallMapHandler(MapHandler):
    '''scala.collection.immutable.Map.Map1 to Map4'''
    name = 'Map'
    requires = (('key1',), ('value1',))

    def items(self, obj):
        for index in range(1, 5):
            key = obj.slot('key%d' % index)
            value = obj.slot('value%d' % index)
            if key is None or value is None:
                return
            yield key, value


class EmptyHandler(LeafHandler):
    def __init__(self, text):
        self.text = text

    def summary(self, obj, depth):
        return self.text


def _popcount(value):
    return bin(value & 0xffffffff).count('1')


class TrieHandlerMixin(object):
    '''The compressed hash-array mapped tries of immutable.HashMap and HashSet.

    A node keeps its payload at the start of `content` and its sub-nodes at
    the end, in reverse order. An item is a tuple of `payload_width` slots.
    '''
    requires = (('rootNode',),)

    def _walk(self, node, budget):
        rt = node.rt
        if node.has('dataMap'):
            content = rt.array(node.ptr('content'))
            if content is None:
                return
            width = self.payload_width
            payload = _popcount(node.int('dataMap') or 0)
            for i in range(payload):
                if budget[0] <= 0:
                    return
                budget[0] -= 1
                yield tuple(content.slot(i * width + j) for j in range(width))
            nodes = _popcount(node.int('nodeMap') or 0)
            for i in range(nodes):
                child = rt.object(content.elem_ptr(content.length - 1 - i))
                if child is not None:
                    for entry in self._walk(child, budget):
                        yield entry
        else:
            # Hash collision node: a Vector of elements, or of key-value tuples
            collisions = node.obj('content')
            if collisions is None:
                return
            for slot in VECTOR.items(collisions):
                if budget[0] <= 0:
                    return
                budget[0] -= 1
                if self.payload_width == 1:
                    yield (slot,)
                else:
                    pair = rt.object(rt.read_ptr(slot.addr) or 0)
                    if pair is not None and pair.has('_1') and pair.has('_2'):
                        yield pair.slot('_1'), pair.slot('_2')

    def _entries(self, obj):
        root = obj.obj('rootNode')
        return self._walk(root, [MAX_CHILDREN]) if root is not None else iter(())

    def size(self, obj):
        root = obj.obj('rootNode')
        return root.int('size') if root is not None else 0


class HashSetHandler(TrieHandlerMixin, SequenceHandler):
    name = 'HashSet'
    payload_width = 1

    def items(self, obj):
        for (slot,) in self._entries(obj):
            yield slot


class HashMapHandler(TrieHandlerMixin, MapHandler):
    name = 'HashMap'
    payload_width = 2

    def items(self, obj):
        return self._entries(obj)


class ChainedTableMixin(object):
    '''Hash tables whose buckets are linked lists of nodes.'''

    def __init__(self, name, key, value=None, next_field=('next',), size=('contentSize',)):
        self.name = name
        self.key = key
        self.value = value
        self.next_field = next_field
        self.size_fields = size
        self.requires = (('table',),)

    def _nodes(self, obj):
        rt = obj.rt
        table = rt.array(obj.ptr('table'))
        if table is None:
            return
        visited = 0
        for i in range(table.length):
            node = rt.object(table.elem_ptr(i))
            while node is not None:
                if visited >= MAX_CHILDREN:
                    return
                visited += 1
                yield node
                node = node.obj(*self.next_field)

    def size(self, obj):
        return obj.int(*self.size_fields)


class ChainedSetHandler(ChainedTableMixin, SequenceHandler):
    def items(self, obj):
        for node in self._nodes(obj):
            slot = node.slot(*self.key)
            if slot is not None:
                yield slot


class ChainedMapHandler(ChainedTableMixin, MapHandler):
    def items(self, obj):
        for node in self._nodes(obj):
            key = node.slot(*self.key)
            value = node.slot(*self.value)
            if key is not None and value is not None:
                yield key, value


class ConcurrentHashMapHandler(ChainedMapHandler):
    '''A bucket of it can also be a tree, or forward to the table that
    replaces this one while the map grows.'''

    def _nodes(self, obj):
        rt = obj.rt
        table = rt.array(obj.ptr('table'))
        if table is None:
            return
        budget = [MAX_CHILDREN]
        for index in range(table.length):
            for node in self._bucket(rt, table, index, budget, 0):
                yield node

    def _bucket(self, rt, table, index, budget, moves):
        node = rt.object(table.elem_ptr(index))
        if node is None:
            return
        kind = node.info.name.rsplit('$', 1)[-1]
        if kind == 'ForwardingNode':
            # Split between the bucket of the same index in the next table
            # and the one a length of this table further
            following = rt.array(node.ptr('nextTable'))
            if following is not None and moves < 32:
                for moved in (index, index + table.length):
                    if moved < following.length:
                        for node in self._bucket(rt, following, moved, budget, moves + 1):
                            yield node
            return
        if kind == 'ReservationNode':
            return  # holds the place of a value being computed
        if kind == 'TreeBin':
            node = node.obj('first')
        while node is not None and budget[0] > 0:
            budget[0] -= 1
            yield node
            node = node.obj('next')


class RangeHandler(LeafHandler):
    requires = (('start',), ('end',))

    def summary(self, obj, depth):
        start, end, step = obj.int('start'), obj.int('end'), obj.int('step')
        word = 'to' if obj.info.name.endswith('Inclusive') else 'until'
        text = 'Range(%d %s %d' % (start, word, end)
        if step not in (None, 1):
            text += ' by %d' % step
        return text + ')'


VECTOR = VectorHandler()
_DEFAULT_HANDLER = ObjectHandler()

# Handlers by the name of a class or of one of its ancestors.
_HANDLERS = {
    'java.lang.String': StringHandler(),
    'java.lang.AbstractStringBuilder': StringBuilderHandler(),
    'scala.collection.mutable.StringBuilder': StringBuilderHandler(),
    'java.lang.Class': ClassHandler(),
    'java.lang.Throwable': ThrowableHandler(),
    'java.lang.Enum': EnumHandler(),
    'java.lang.Thread': ThreadHandler(),
    'scala.runtime.BoxedUnit': UnitHandler(),
    'scala.Some': OptionHandler(),
    'scala.None$': OptionHandler(),
    'scala.collection.immutable.$colon$colon': ListHandler(),
    'scala.collection.immutable.Nil$': EmptyHandler('List()'),
    'scala.collection.immutable.Vector': VECTOR,
    'scala.collection.immutable.Range': RangeHandler(),
    'scala.collection.immutable.HashMap': HashMapHandler(),
    'scala.collection.immutable.HashSet': HashSetHandler(),
    'scala.collection.immutable.Map$EmptyMap$': EmptyHandler('Map()'),
    'scala.collection.immutable.Set$EmptySet$': EmptyHandler('Set()'),
    'scala.collection.mutable.ArrayBuffer': ArrayBackedHandler('ArrayBuffer', ('array',), ('size0',)),
    'scala.collection.mutable.ArraySeq': ArrayBackedHandler('ArraySeq', ('array',)),
    'scala.collection.immutable.ArraySeq': ArrayBackedHandler('ArraySeq', ('unsafeArray',)),
    'scala.collection.mutable.WrappedArray': ArrayBackedHandler('WrappedArray', ('array',)),
    'scala.collection.mutable.HashMap': ChainedMapHandler(
        'HashMap', ('_key', 'key'), ('_value', 'value'), next_field=('_next', 'next')),
    'scala.collection.mutable.HashSet': ChainedSetHandler(
        'HashSet', ('_key', 'key'), next_field=('_next', 'next')),
    'java.util.ArrayList': ArrayBackedHandler('ArrayList', ('inner',), ('_size',)),
    'java.util.HashMap': ChainedMapHandler('HashMap', ('key',), ('value',)),
    'java.util.concurrent.ConcurrentHashMap': ConcurrentHashMapHandler(
        'ConcurrentHashMap', ('key',), ('val',), size=('baseCount',)),
}

for _name in ('Integer', 'Long', 'Short', 'Byte', 'Character', 'Boolean', 'Float', 'Double'):
    _HANDLERS['java.lang.' + _name] = BoxHandler()
for _name in ('UByte', 'UShort', 'UInt', 'ULong', 'USize'):
    _HANDLERS['scala.scalanative.unsigned.' + _name] = UnsignedHandler()
for _index in range(1, 23):
    _HANDLERS['scala.Tuple%d' % _index] = TupleHandler()
for _index in range(1, 5):
    _HANDLERS['scala.collection.immutable.Map$Map%d' % _index] = SmallMapHandler()
    _HANDLERS['scala.collection.immutable.Set$Set%d' % _index] = SmallSetHandler()


def find_handler(info):
    if info.array_kind is not None:
        return _ARRAY_HANDLER
    for name in info.ancestors:
        handler = _HANDLERS.get(name)
        if handler is not None and handler.accepts(info):
            return handler
    return _DEFAULT_HANDLER


_ARRAY_HANDLER = ArrayHandler()


# ----- LLDB data formatters -----

_scala_types = {}


def is_scala_class_type(sbtype):
    '''Whether a debugger type describes a Scala class, trait or array.

    The toolchain describes them as classes that inherit, directly or not,
    from the object header; a trait has neither fields nor a header.
    '''
    name = sbtype.GetName()
    if not name:
        return False
    try:
        return _scala_types[name]
    except KeyError:
        pass
    result = False
    if sbtype.GetTypeClass() == lldb.eTypeClassClass and '::' not in name and '<' not in name:
        result = _has_object_header(sbtype, set()) or _is_trait_like(sbtype, set())
    _scala_types[name] = result
    return result


def _has_object_header(sbtype, seen):
    name = sbtype.GetName()
    if name in (OBJECT_HEADER, ARRAY_HEADER):
        return True
    if name in seen:
        return False
    seen.add(name)
    for i in range(sbtype.GetNumberOfDirectBaseClasses()):
        if _has_object_header(sbtype.GetDirectBaseClassAtIndex(i).GetType(), seen):
            return True
    return False


def _is_trait_like(sbtype, seen):
    name = sbtype.GetName()
    if name in seen:
        return True
    seen.add(name)
    if sbtype.GetNumberOfFields() > 0 or sbtype.GetTypeClass() != lldb.eTypeClassClass:
        return False
    for i in range(sbtype.GetNumberOfDirectBaseClasses()):
        if not _is_trait_like(sbtype.GetDirectBaseClassAtIndex(i).GetType(), seen):
            return False
    return True


def matches_scala_object(sbtype, internal_dict):
    '''Formatter match callback: objects and pointers to objects.'''
    try:
        if sbtype.IsPointerType() or sbtype.IsReferenceType():
            sbtype = sbtype.GetPointeeType()
        return is_scala_class_type(sbtype.GetCanonicalType())
    except Exception as e:
        log.exception('%s', e)
        return False


def object_address(valobj):
    '''Address of the object a value is, or points to; 0 when there is none.'''
    value = valobj.GetNonSyntheticValue()
    sbtype = value.GetType()
    if sbtype.IsPointerType() or sbtype.IsReferenceType():
        return value.GetValueAsUnsigned(0)
    addr = value.GetLoadAddress()
    return 0 if addr == lldb.LLDB_INVALID_ADDRESS else addr


def object_summary(valobj, internal_dict, options=None):
    try:
        rt = runtime_for(valobj.GetTarget())
        if rt is None:
            return ''
        addr = object_address(valobj)
        if not addr:
            sbtype = valobj.GetNonSyntheticValue().GetType()
            return 'null' if sbtype.IsPointerType() else ''
        if rt.object(addr) is None:
            return ''
        return rt.summary(addr)
    except Exception as e:
        log.exception('%s', e)
        return ''


class ScalaObjectProvider(object):
    '''Synthetic children of a Scala object, chosen by its runtime class.

    They are read from the program as they are asked for: of a long
    collection a debugger shows the first few hundred elements at most.
    '''

    def __init__(self, valobj, internal_dict):
        self.valobj = valobj
        self.update()

    def update(self):
        self.slots = []
        # The slots not read yet; None until the object is looked at
        self.pending = None
        return False

    def _object(self):
        rt = runtime_for(self.valobj.GetTarget())
        return rt.object(object_address(self.valobj)) if rt else None

    def _read(self, count):
        '''The children known so far, the first `count` of them if there are as many.'''
        try:
            if self.pending is None:
                obj = self._object()
                self.pending = iter(obj.info.handler.children(obj)) if obj is not None else iter(())
            while len(self.slots) < count:
                slot = next(self.pending, None)
                if slot is None:
                    break
                if slot.type is not None:
                    self.slots.append(slot)
        except Exception as e:
            log.exception('%s', e)
        return self.slots

    def has_children(self):
        try:
            obj = self._object()
            return obj is not None and obj.info.handler.has_children(obj)
        except Exception as e:
            log.exception('%s', e)
            return False

    def num_children(self, max_children=None):
        limit = MAX_CHILDREN if max_children is None else min(max_children, MAX_CHILDREN)
        return len(self._read(limit))

    def get_child_index(self, name):
        for index, slot in enumerate(self._read(MAX_CHILDREN)):
            if slot.name == name:
                return index
        return -1

    def get_child_at_index(self, index):
        slots = self._read(index + 1)
        if not 0 <= index < len(slots):
            return None
        slot = slots[index]
        child = self.valobj.CreateValueFromAddress(slot.name, slot.addr, slot.type)
        if slot.format is not None:
            child.SetFormat(slot.format)
        return child


# ----- Frames -----

MAX_ARGUMENT_LENGTH = 48

# Functions of the runtime that are of no interest when following user code.
# Matched against mangled names, with any number of leading underscores.
_RUNTIME_FRAME_PREFIXES = (
    'scala.scalanative.runtime.',
    'scala.runtime.',
    # How threads park, sleep and start on each platform
    'java.lang.impl.',
)


def _is_runtime_owner(owner):
    return owner is not None and owner.startswith(_RUNTIME_FRAME_PREFIXES)


def linkage_name(function, symbol):
    '''The linkage name of a function, from its debug metadata or its symbol.'''
    if function.IsValid():
        name = function.GetMangledName() or function.GetName()
        if name:
            return name
    if symbol.IsValid():
        return symbol.GetMangledName() or symbol.GetName()
    return None


def frame_symbol_name(frame):
    '''The linkage name of the function of a frame.'''
    return linkage_name(frame.GetFunction(), frame.GetSymbol())


def scala_frames(thread, limit):
    '''The innermost frames of Scala functions, with their demangled names.'''
    for index in range(min(thread.GetNumFrames(), limit)):
        frame = thread.GetFrameAtIndex(index)
        demangled = demangle(frame_symbol_name(frame) or '')
        if demangled is not None:
            yield frame, demangled


def frame_this(rt, frame):
    '''The object a frame runs a method of, None when it cannot be told.'''
    this = frame.FindVariable('this')
    return rt.object(object_address(this)) if this.IsValid() else None


def frame_arguments(frame):
    '''`name=value` for the arguments of a frame, without the receiver.'''
    parts = []
    try:
        arguments = frame.GetVariables(True, False, False, True)
    except Exception:
        return None
    for index in range(arguments.GetSize()):
        value = arguments.GetValueAtIndex(index)
        name = value.GetName()
        if name == 'this':
            continue
        shown = value.GetSummary() or value.GetValue() or '?'
        if len(shown) > MAX_ARGUMENT_LENGTH:
            shown = shown[:MAX_ARGUMENT_LENGTH - 3] + '...'
        parts.append('%s=%s' % (name, shown))
    return ', '.join(parts)


def frame_function_name(frame, internal_dict=None):
    '''Name of the function of a frame, as shown in backtraces.

    Used by the frame and thread formats in place of
    `${function.name-with-args}`: Scala names are demangled.
    '''
    try:
        name = frame_symbol_name(frame)
        demangled = demangle(name) if name else None
        if demangled is None:
            # Not a Scala function: what LLDB would have shown
            shown = frame.GetDisplayFunctionName() or frame.GetFunctionName() or name
            return shown or '???'
        text = demangled.qualified_name
        if demangled.params is not None:
            arguments = frame_arguments(frame) if frame.GetFunction().IsValid() else None
            if arguments is None:
                arguments = ', '.join(short_type_name(p) for p in demangled.params)
            text += '(%s)' % arguments
        return text
    except Exception as e:
        log.exception('%s', e)
        return frame.GetFunctionName() or '???'


def _is_runtime_function(demangled):
    return _is_runtime_owner(demangled.owner) or demangled.kind == 'generated'


def is_runtime_frame(frame):
    '''Frames of the Scala Native runtime, hidden from `sn bt` by default.'''
    name = frame_symbol_name(frame)
    if not name:
        return False
    demangled = demangle(name)
    if demangled is not None:
        return _is_runtime_function(demangled)
    return name.lstrip('_').startswith('scalanative_')


_LIBRARY_PREFIXES = ('java.', 'javax.', 'scala.')


def innermost_user_frame(thread):
    '''The frame that tells most about what a thread does: the innermost one
    outside of the Java and Scala libraries, else of Scala code at all.'''
    fallback = None
    for frame, demangled in scala_frames(thread, 96):
        if demangled.owner is None or _is_runtime_function(demangled):
            continue
        if not demangled.owner.startswith(_LIBRARY_PREFIXES):
            return frame
        if fallback is None:
            fallback = frame
    return fallback


def frame_location(frame):
    '''The function of a frame and where in the sources, or in which module.'''
    line = frame.GetLineEntry()
    text = frame_function_name(frame)
    if line.IsValid() and line.GetFileSpec().GetFilename():
        text += ' at %s:%d' % (line.GetFileSpec().GetFilename(), line.GetLine())
    else:
        module = frame.GetModule().GetFileSpec().GetFilename()
        if module:
            text += ' in %s' % module
    return text


def append_backtrace(result, thread, full, count=None):
    '''The frames of a thread, without those of the runtime unless `full`.'''
    shown = hidden = 0
    for frame in thread:
        if count is not None and shown >= count:
            break
        if not full and is_runtime_frame(frame):
            hidden += 1
            continue
        result.AppendMessage('    frame #%d: %s' % (frame.GetFrameID(), frame_location(frame)))
        shown += 1
    if hidden:
        result.AppendMessage('    (%d runtime frames hidden, `-f` shows them)' % hidden)


def append_where(result, thread):
    '''One line for what a thread is doing.'''
    frame = innermost_user_frame(thread)
    if frame is not None:
        result.AppendMessage('    at ' + frame_location(frame))


def setting(debugger, name):
    '''The value of an LLDB setting, None when it has none.'''
    value = lldb.SBDebugger.GetInternalVariableValue(name, debugger.GetInstanceName())
    if value is None or value.GetSize() == 0:
        return None
    return value.GetStringAtIndex(0)


def install_frame_formats(debugger):
    '''Demangled function names in backtraces and in the thread list.'''
    replacement = '${script.frame:%s.frame_function_name}' % MODULE
    for name in ('frame-format', 'frame-format-unique', 'thread-format'):
        value = setting(debugger, name)
        if value is None:
            continue
        updated = value
        for variable in ('${function.name-with-args}', '${function.name-without-args}'):
            updated = updated.replace(variable, replacement)
        if updated != value:
            lldb.SBDebugger.SetInternalVariable(name, updated, debugger.GetInstanceName())


# ----- Stepping -----

# Stepping into these would lead through the boxing of values, the
# initialization of objects and other runtime support code.
_STEP_AVOID = (
    r'_+SM[0-9]+-?scala\.scalanative\.runtime\.',
    r'_+SM[0-9]+-?scala\.runtime\.',
    # Accessors of objects: `Foo$.<load>`
    r'_+SM[^ ]*G4load$',
    r'scalanative_',
)


def install_step_filters(debugger, extra=()):
    patterns = ['std::'] + list(_STEP_AVOID) + list(extra)
    lldb.SBDebugger.SetInternalVariable(
        'target.process.thread.step-avoid-regexp', '^(%s)' % '|'.join(patterns),
        debugger.GetInstanceName())


# ----- GC safepoints -----

SAFEPOINT_TRAP_SYMBOL = 'scalanative_GC_yieldpoint_trap'
_FAULT_SIGNALS = ('SIGSEGV', 'SIGBUS')


# Where the symbols looked up are, by process: searching every module for a
# name is slow, and some are needed at every stop.
_symbols = {}


def find_symbol_address(target, name):
    '''The address a symbol is loaded at, None when there is none (yet).'''
    process = target.GetProcess()
    key = (process.GetUniqueID(), name) if process.IsValid() else None
    address = _symbols.get(key)
    if address is None:
        for context in target.FindSymbols(name):
            address = context.GetSymbol().GetStartAddress()
            if address.IsValid():
                break
        else:
            return None
        if key is not None:
            if len(_symbols) > 256:
                _symbols.clear()
            _symbols[key] = address
    # Resolved every time: the program may not have been loaded when the
    # symbol was found
    loaded = address.GetLoadAddress(target)
    return None if loaded == lldb.LLDB_INVALID_ADDRESS else loaded


def is_arm64(target):
    return target.GetTriple().startswith(('arm64', 'aarch64'))


def safepoint_trap_address(process):
    '''Address the mutator threads read to reach a safepoint, None without traps.'''
    symbol = find_symbol_address(process.GetTarget(), SAFEPOINT_TRAP_SYMBOL)
    if symbol is None:
        return None
    error = lldb.SBError()
    trap = process.ReadPointerFromMemory(symbol, error)
    return trap if error.Success() and trap else None


def _fault_address(thread):
    '''Address of the memory access a thread faulted on, None when unknown.'''
    reason = thread.GetStopReason()
    if reason == lldb.eStopReasonException:
        # Mach exception: type, code, address
        if thread.GetStopReasonDataCount() >= 3:
            return thread.GetStopReasonDataAtIndex(2)
        return None
    if reason == lldb.eStopReasonSignal and hasattr(thread, 'GetSiginfo'):
        siginfo = thread.GetSiginfo()
        if siginfo.IsValid():
            for path in ('._sifields._sigfault.si_addr', '.si_addr'):
                addr = siginfo.GetValueForExpressionPath(path)
                if addr.IsValid():
                    return addr.GetValueAsUnsigned(0)
    return None


def is_safepoint_fault(thread, trap):
    '''Whether a thread stopped because it polled an armed GC safepoint.'''
    reason = thread.GetStopReason()
    if reason == lldb.eStopReasonSignal:
        signals = thread.GetProcess().GetUnixSignals()
        name = signals.GetSignalAsCString(thread.GetStopReasonDataAtIndex(0))
        if name not in _FAULT_SIGNALS:
            return False
    elif reason == lldb.eStopReasonException:
        if 'EXC_BAD_ACCESS' not in (thread.GetStopDescription(128) or ''):
            return False
    else:
        return False
    # A poll reads the word at the trap address, nothing next to it
    fault = _fault_address(thread)
    if fault is not None:
        return fault == trap
    # The fault address is not reported: what the instruction reads
    return _reads_address(thread.GetFrameAtIndex(0), trap)


def _reads_address(frame, address):
    '''Whether the instruction a frame is at reads memory through a register
    that holds the address. False when that cannot be told.'''
    target = frame.GetThread().GetProcess().GetTarget()
    instructions = target.ReadInstructions(frame.GetPCAddress(), 1)
    if instructions.GetSize() != 1:
        return False
    instruction = instructions.GetInstructionAtIndex(0)
    name = loaded_through(instruction.GetMnemonic(target), instruction.GetOperands(target))
    if name is None:
        return False
    register = frame.FindRegister(name)
    return register.IsValid() and register.GetValueAsUnsigned(0) == address


# A load of a word into a register, from the address in another one: all a
# poll is. By mnemonic, the operands with the register read through.
_PLAIN_LOADS = (
    # AArch64: ldr x16, [x8]
    (('ldr',), re.compile(r'^\w+,\s*\[(\w+)\]$')),
    # x86-64, as AT&T and as Intel write it: movq (%rax), %rcx; mov rcx, qword ptr [rax]
    (('mov', 'movq'), re.compile(r'^\(%(\w+)\),\s*%\w+$')),
    (('mov', 'movq'), re.compile(r'^\w+,\s*(?:qword ptr )?\[(\w+)\]$')),
)


def loaded_through(mnemonic, operands):
    '''The register an instruction loads a word through, None when it is
    anything but such a load: one that also writes memory, or reads it at an
    offset, can fault for a reason of its own.'''
    mnemonic = (mnemonic or '').strip().lower()
    operands = (operands or '').strip()
    for mnemonics, pattern in _PLAIN_LOADS:
        match = pattern.match(operands) if mnemonic in mnemonics else None
        if match:
            return match.group(1)
    return None


# How many stops were only safepoint polls, which the program was resumed from
safepoint_stops_resumed = 0


class SafepointStopHook(object):
    '''Resumes the program when it only stopped to let the GC run.

    With trap-based yieldpoints the GC stops the threads by making a page
    inaccessible; each thread then faults on it and waits in its signal
    handler. A debugger sees these faults as crashes.
    '''

    def __init__(self, target, extra_args, internal_dict):
        pass

    def handle_stop(self, exe_ctx, stream):
        try:
            process = exe_ctx.GetProcess()
            stopped = [thread for thread in process if thread.GetStopReason() not in (
                lldb.eStopReasonNone, lldb.eStopReasonInvalid)]
            # A breakpoint or a step, as most stops are: nothing to look up
            faults = (lldb.eStopReasonSignal, lldb.eStopReasonException)
            if not stopped or any(t.GetStopReason() not in faults for t in stopped):
                return True
            trap = safepoint_trap_address(process)
            if trap is None:
                return True
            if not all(is_safepoint_fault(thread, trap) for thread in stopped):
                return True
            # Only safepoint polls: nothing the user asked to stop for
            global safepoint_stops_resumed
            safepoint_stops_resumed += 1
            return False
        except Exception as e:
            log.exception('%s', e)
            return True


def install_stop_hook(debugger):
    interpreter = debugger.GetCommandInterpreter()
    listing = lldb.SBCommandReturnObject()
    interpreter.HandleCommand('target stop-hook list', listing)
    if 'SafepointStopHook' in (listing.GetOutput() or ''):
        return
    interpreter.HandleCommand(
        'target stop-hook add -P %s.SafepointStopHook' % MODULE, lldb.SBCommandReturnObject())


# ----- Commands -----

class CommandError(Exception):
    pass


def _require_process(exe_ctx):
    process = exe_ctx.GetProcess()
    if process is None or not process.IsValid() or process.GetState() != lldb.eStateStopped:
        raise CommandError('the program has to be stopped in the debugger')
    return process


def _require_frame(exe_ctx):
    frame = exe_ctx.GetFrame()
    if not frame.IsValid():
        raise CommandError('no frame selected')
    return frame


def _target(debugger, exe_ctx):
    target = exe_ctx.GetTarget()
    return target if target.IsValid() else debugger.GetSelectedTarget()


def _runtime(exe_ctx):
    _require_process(exe_ctx)
    rt = runtime_for(exe_ctx.GetTarget())
    if rt is None:
        raise CommandError('no Scala Native debug metadata found, build with '
                           'nativeConfig ~= { _.withSourceLevelDebuggingConfig(_.enableAll) }')
    return rt


def describe_thread(thread):
    text = 'thread #%d' % thread.GetIndexID()
    name = thread.GetName()
    if name:
        text += ", name = '%s'" % name
    description = thread.GetStopDescription(128)
    if description and thread.GetStopReason() != lldb.eStopReasonNone:
        text += ', stop reason = %s' % description
    return text


def cmd_bt(debugger, args, exe_ctx, result):
    '''sn bt [-a] [-f] [<count>]
    Backtrace of the selected thread with Scala names, without the frames of
    the runtime. -a: all threads; -f: every frame; <count>: frames to show.'''
    process = _require_process(exe_ctx)
    all_threads = full = False
    count = None
    for arg in args.split():
        if arg in ('-a', '--all'):
            all_threads = True
        elif arg in ('-f', '--full'):
            full = True
        elif arg.isdigit():
            count = int(arg)
        else:
            raise CommandError('unknown argument: %s' % arg)
    selected = exe_ctx.GetThread()
    if not selected.IsValid():
        selected = process.GetSelectedThread()
    threads = list(process) if all_threads else [selected]
    for thread in threads:
        marker = '*' if thread.GetThreadID() == selected.GetThreadID() else ' '
        result.AppendMessage('%s %s' % (marker, describe_thread(thread)))
        append_backtrace(result, thread, full, count)


def _breakpoint_matches(spec, demangled):
    '''Whether a demangled function is what `sn break <spec>` names.'''
    if demangled.kind not in ('method', 'ctor', 'duplicate', 'clinit'):
        return False
    owner, _, method = spec.rpartition('.')
    if method != demangled.name:
        return False
    if not owner:
        return True
    actual = demangled.owner or ''
    for candidate in (actual, actual.rstrip('$')):
        if candidate == owner or candidate.endswith('.' + owner):
            return True
    return False


def find_functions(target, spec):
    '''Mangled names of the functions matching `Class.method`.'''
    method = spec.rpartition('.')[2]
    if method == '<init>':
        pattern = r'^_*SM[0-9].*R'
    elif method == '<clinit>':
        pattern = r'^_*SM[0-9].*I$'
    else:
        pattern = r'^_*SM[0-9].*D%s' % re.escape(mangle_ident(method))
    found = {}
    for context in target.FindGlobalFunctions(pattern, 100000, lldb.eMatchTypeRegex):
        name = linkage_name(context.GetFunction(), context.GetSymbol())
        demangled = demangle(name) if name else None
        if demangled is not None and _breakpoint_matches(spec, demangled):
            found[name.lstrip('_')] = demangled
    return found


def cmd_break(debugger, args, exe_ctx, result):
    '''sn break <Class.method>
    Breakpoint on a Scala method by its source name: `Test.main`,
    `scala.Option.map`, `Point.<init>` for a constructor. The class may be
    given without its package, an object with or without its `$`.'''
    spec = args.strip()
    if not spec:
        raise CommandError('usage: sn break <Class.method>')
    target = _target(debugger, exe_ctx)
    found = find_functions(target, spec)
    if not found:
        raise CommandError('no Scala method matches %s' % spec)
    pattern = '^_*(%s)$' % '|'.join(re.escape(name) for name in sorted(found))
    breakpoint = target.BreakpointCreateByRegex(pattern)
    result.AppendMessage('Breakpoint %d: %d location%s' % (
        breakpoint.GetID(), breakpoint.GetNumLocations(),
        '' if breakpoint.GetNumLocations() == 1 else 's'))
    for name in sorted(found)[:20]:
        result.AppendMessage('  ' + found[name].signature())
    if len(found) > 20:
        result.AppendMessage('  ... %d more' % (len(found) - 20))


# The class `sn catch` stops for, by breakpoint: (target, class) for each
# target that has a breakpoint of that identifier
_throw_filters = {}


def _argument_register(target, frame):
    triple = target.GetTriple()
    if is_arm64(target):
        name = 'x0'
    elif triple.startswith('x86_64'):
        name = 'rcx' if 'windows' in triple else 'rdi'
    elif triple.startswith(('riscv', 'loongarch')):
        name = 'a0'
    else:
        return None
    register = frame.FindRegister(name)
    return register.GetValueAsUnsigned(0) if register.IsValid() else None


def thrown_exception(frame):
    '''The exception being thrown by the `scalanative_throw` of a frame.'''
    target = frame.GetThread().GetProcess().GetTarget()
    rt = runtime_for(target)
    addr = _argument_register(target, frame)
    if rt is None or not addr:
        return None
    return rt.object(addr)


def on_throw(frame, location, *unused):
    '''Breakpoint callback of `sn catch`: stops for the requested classes.'''
    try:
        target = frame.GetThread().GetProcess().GetTarget()
        wanted = None
        for owner, name in _throw_filters.get(location.GetBreakpoint().GetID(), ()):
            if owner == target:
                wanted = name
        exception = thrown_exception(frame)
        if exception is None:
            return True
        if wanted:
            names = exception.info.ancestors
            if not any(n == wanted or n.endswith('.' + wanted) for n in names):
                return False
        print('Scala exception thrown: %s' % exception.rt.summary(exception.addr))
        return True
    except Exception as e:
        log.exception('%s', e)
        return True


def cmd_catch(debugger, args, exe_ctx, result):
    '''sn catch [<Class>]
    Stops when an exception is thrown; with a class, only for its instances
    and those of its subclasses: `sn catch IllegalStateException`. The frame
    that throws is frame #1. Remove with `breakpoint delete`.'''
    wanted = args.strip() or None
    target = _target(debugger, exe_ctx)
    breakpoint = target.BreakpointCreateByName('scalanative_throw')
    breakpoint.SetScriptCallbackFunction(MODULE + '.on_throw')
    filters = _throw_filters.setdefault(breakpoint.GetID(), [])
    filters[:] = [(owner, name) for owner, name in filters
                  if owner.IsValid() and owner != target]
    filters.append((target, wanted))
    result.AppendMessage('Breakpoint %d: stops when %s is thrown' % (
        breakpoint.GetID(), wanted or 'an exception'))


def _path_steps(path):
    '''Splits `a.b(2).c("k")` into the names of the children to follow.'''
    steps = []
    token = ''
    index = 0
    while index < len(path):
        ch = path[index]
        if ch == '.':
            if token:
                steps.append(token)
            token = ''
        elif ch in '([':
            if token:
                steps.append(token)
            token = ''
            close = ')' if ch == '(' else ']'
            depth = 1
            end = index + 1
            quoted = False
            while end < len(path) and depth:
                c = path[end]
                if c == '"' and path[end - 1] != '\\':
                    quoted = not quoted
                elif not quoted and c == ch:
                    depth += 1
                elif not quoted and c == close:
                    depth -= 1
                end += 1
            if depth:
                raise CommandError('unbalanced %s in %s' % (ch, path))
            steps.append('[%s]' % path[index + 1:end - 1].strip())
            index = end - 1
        else:
            token += ch
        index += 1
    if token:
        steps.append(token)
    return steps


def evaluate_path(frame, path):
    '''The value a Scala-like path refers to: `person.nick.value`, `list(1)`,
    `map("key")`. Unlike `frame variable`, references need no `->`.'''
    steps = _path_steps(path.strip())
    if not steps:
        raise CommandError('usage: sn print <variable>[.field | (index)]...')
    value = frame.FindVariable(steps[0])
    if not value.IsValid():
        # A field of the enclosing object
        this = frame.FindVariable('this')
        if this.IsValid():
            value = this.GetChildMemberWithName(steps[0])
    if not value.IsValid():
        raise CommandError('no variable named %s in the selected frame' % steps[0])
    walked = steps[0]
    for step in steps[1:]:
        child = value.GetChildMemberWithName(step)
        if step.endswith(' #1]') and not child.IsValid():
            # The first of the entries whose keys are shown alike
            child = value.GetChildMemberWithName(step[:-4] + ']')
        elif step.startswith('[') and child.IsValid():
            if value.GetChildMemberWithName(step[:-1] + ' #2]').IsValid():
                key = step[1:-1]
                raise CommandError(
                    '%s has several entries whose key is shown as %s: select one with '
                    '(%s #1), (%s #2), ...' % (walked, key, key, key))
        if not child.IsValid():
            names = [value.GetChildAtIndex(i).GetName()
                     for i in range(min(value.GetNumChildren(), 12))]
            raise CommandError('%s has no child %s; it has: %s' % (
                walked, step, ', '.join(n for n in names if n) or 'no children'))
        value = child
        walked += step if step.startswith('[') else '.' + step
    return value


# Lines `sn print` shows of a value and its children
MAX_PRINTED_LINES = 2000


def format_value(value, name, depth, indent='', enclosing=()):
    '''The lines showing a value and `depth` levels of its children, one at a
    time. An object is not shown again inside of itself.'''
    shown = value.GetSummary() or value.GetValue() or ''
    # Only a reference can lead back to an object it is in; a structure held
    # by value starts where its first field does
    sbtype = value.GetNonSyntheticValue().GetType()
    by_reference = sbtype.IsPointerType() or sbtype.IsReferenceType()
    addr = object_address(value) if by_reference else 0
    if addr and addr in enclosing:
        yield '%s%s = %s (shown above)' % (indent, name, shown)
        return
    yield '%s%s = %s' % (indent, name, shown)
    if depth > 0:
        if addr:
            enclosing += (addr,)
        count = value.GetNumChildren()
        for index in range(min(count, 100)):
            child = value.GetChildAtIndex(index)
            for line in format_value(child, child.GetName(), depth - 1, indent + '  ', enclosing):
                yield line
        if count > 100:
            yield '%s  ... %d more' % (indent, count - 100)


def cmd_print(debugger, args, exe_ctx, result):
    '''sn print [-d <depth>] <path>
    Shows a value reached from a variable of the selected frame, following
    fields and elements as in Scala: `person.nick.value`, `list(1)`,
    `map("key").name`. -d: levels of children to show, 1 by default.'''
    _require_process(exe_ctx)
    depth = 1
    path = args.strip()
    if path.startswith('-d'):
        parts = path.split(None, 2)
        if len(parts) < 3 or not parts[1].isdigit():
            raise CommandError('usage: sn print [-d <depth>] <path>')
        depth = int(parts[1])
        path = parts[2]
    value = evaluate_path(_require_frame(exe_ctx), path)
    lines = format_value(value, '(%s) %s' % (value.GetTypeName(), path), depth)
    for line in itertools.islice(lines, MAX_PRINTED_LINES):
        result.AppendMessage(line)
    if next(lines, None) is not None:
        result.AppendMessage('... cut after %d lines' % MAX_PRINTED_LINES)


def cmd_demangle(debugger, args, exe_ctx, result):
    '''sn demangle <symbol>...
    Shows the Scala names of mangled symbols.'''
    names = args.split()
    if not names:
        raise CommandError('usage: sn demangle <symbol>...')
    for name in names:
        demangled = demangle(name)
        result.AppendMessage('%s -> %s' % (
            name,
            demangled.signature(short_types=False) if demangled else 'not a Scala Native symbol'))


def cmd_step_avoid(debugger, args, exe_ctx, result):
    '''sn step-avoid [<package or class prefix>...]
    Makes `step` skip the functions of the given packages in addition to
    those of the runtime, for example `sn step-avoid scala. java.`. Without
    arguments only the runtime is skipped.'''
    prefixes = args.split()
    extra = [r'_+SM[0-9]+-?' + re.escape(prefix) for prefix in prefixes]
    install_step_filters(debugger, extra)
    result.AppendMessage('step skips the runtime%s' % (
        ' and ' + ', '.join(prefixes) if prefixes else ''))


_COMMANDS = {}
# Kept when LLDB loads this file again, which a command can make it do
_commands_running = globals().get('_commands_running', 0)


def register_command(function, *names):
    for name in names:
        _COMMANDS[name] = function


def sn_command(debugger, command, exe_ctx, result, internal_dict):
    name, _, args = command.strip().partition(' ')
    if not name or name == 'help':
        topic = _COMMANDS.get(args.strip())
        if topic is not None:
            result.AppendMessage(topic.__doc__)
            return
        result.AppendMessage('Scala Native commands:')
        seen = []
        for function in _COMMANDS.values():
            if function not in seen:
                seen.append(function)
                result.AppendMessage('  ' + function.__doc__.split('\n')[0])
        result.AppendMessage('`sn help <command>` describes a command.')
        return
    function = _COMMANDS.get(name)
    if function is None:
        result.SetError('unknown command `sn %s`, see `sn help`' % name)
        return
    global _commands_running
    _commands_running += 1
    try:
        function(debugger, args, exe_ctx, result)
    except CommandError as e:
        result.SetError(str(e))
    except Exception as e:
        log.exception('%s', e)
        result.SetError('sn %s failed: %s' % (name, e))
    finally:
        _commands_running -= 1


register_command(cmd_bt, 'bt', 'backtrace')
register_command(cmd_break, 'break', 'b')
register_command(cmd_catch, 'catch')
register_command(cmd_print, 'print', 'p')
register_command(cmd_demangle, 'demangle')
register_command(cmd_step_avoid, 'step-avoid')


# ----- Threads -----

REGISTRY_MODULE = 'scala.scalanative.runtime.NativeThread$Registry$'
MAIN_THREAD_MODULE = 'java.lang.Thread$MainThread$'
NATIVE_THREAD_STATE = 'scala$scalanative$runtime$NativeThread$$_state'

_WAITING_STATES = ('Waiting', 'WaitingWithTimeout', 'WaitingOnMonitorEnter',
                   'ParkedWaiting', 'ParkedWaitingTimed')

# NativeThread.State -> java.lang.Thread.State
_THREAD_STATES = {
    'New': 'NEW',
    'Running': 'RUNNABLE',
    'Waiting': 'WAITING',
    'WaitingWithTimeout': 'TIMED_WAITING',
    'WaitingOnMonitorEnter': 'BLOCKED',
    'ParkedWaiting': 'WAITING',
    'ParkedWaitingTimed': 'TIMED_WAITING',
    'Terminated': 'TERMINATED',
}


def module_instance(rt, name):
    '''The instance of a Scala `object`, None when it is not initialized.'''
    prefix = '_SM' + mangle_ident(name)
    slot = find_symbol_address(rt.target, prefix + 'G4slot')
    if slot is not None:
        instance = rt.read_ptr(slot)
        # Tagged while the object is being initialized
        if instance and not instance & 1:
            return rt.object(instance)
        return None
    # An object without state is a constant
    instance = find_symbol_address(rt.target, prefix + 'G8instance')
    return rt.object(instance) if instance else None


def identity(obj):
    '''An object as `Class@address`, without its contents.'''
    return '%s@0x%x' % (obj.info.name, obj.addr)


class JavaThread(object):
    '''A platform thread of the program, as the Java API sees it.'''

    def __init__(self, rt, thread, native):
        self.rt = rt
        self.thread = thread
        self.name = thread.string('name') or '?'
        self.id = thread.int('tid')
        context = thread.obj('platformCtx')
        self.daemon = bool(context.int('daemon')) if context is not None else False
        self.native = native
        self.os_id = 0
        self.runtime_state = None
        if native is not None:
            self.os_id = native.int('osThreadId') or 0
            state = native.obj(NATIVE_THREAD_STATE)
            if state is not None:
                # scala.scalanative.runtime.NativeThread$State$Running$
                self.runtime_state = state.info.name.rstrip('$').rsplit('$', 1)[-1]
        self.state = _THREAD_STATES.get(self.runtime_state, 'UNKNOWN')
        self.lldb_thread = None
        if self.os_id:
            candidate = rt.process.GetThreadByID(self.os_id)
            if candidate.IsValid():
                self.lldb_thread = candidate
        self._waits_for = None

    def waits_for(self):
        '''What the thread waits for, as (object, monitor, owner, in Object.wait).

        The object is the one whose monitor the thread wants to enter or
        waits on, or the blocker it parked for; the owner is the Java thread
        object that holds that monitor. Any of the three may be None.
        '''
        if self._waits_for is None:
            self._waits_for = self._find_waits_for()
        return self._waits_for

    def _find_waits_for(self):
        rt = self.rt
        if self.runtime_state not in _WAITING_STATES:
            return None, None, None, False
        in_wait, obj, monitor = (monitor_frames(rt, self.lldb_thread)
                                 if self.lldb_thread else (False, None, None))
        if self.runtime_state == 'WaitingOnMonitorEnter':
            owner = None
            if obj is not None:
                owner, inflated = lock_state(rt, obj)
                monitor = inflated or monitor
            if monitor is not None and owner is None:
                owner = monitor.obj('ownerThread')
            return obj, monitor, owner, False
        if in_wait:
            # Object.wait parks the thread; it has released the monitor
            return obj, monitor, None, True
        return self.thread.obj('parkBlocker'), None, None, False

    def in_object_wait(self):
        return self.waits_for()[3]

    def activity(self):
        '''What a thread that does not run is doing, None for the others.'''
        if self.runtime_state not in _WAITING_STATES:
            return None
        if self.runtime_state == 'WaitingOnMonitorEnter':
            return 'on a monitor'
        if self.in_object_wait():
            return 'in Object.wait'
        return 'parked or sleeping' if 'Timed' in self.runtime_state else 'parked'

    def header(self):
        text = '"%s" #%s' % (self.name, self.id)
        if self.daemon:
            text += ' daemon'
        text += ' %s' % self.state
        activity = self.activity()
        if activity:
            text += ' (%s)' % activity
        if self.lldb_thread is not None:
            text += ', thread #%d' % self.lldb_thread.GetIndexID()
        elif self.os_id:
            text += ', os thread %d' % self.os_id
        return text

    def waiting_line(self, threads_by_addr):
        obj, monitor, owner, in_wait = self.waits_for()
        if obj is None and monitor is None:
            return None
        if self.runtime_state == 'WaitingOnMonitorEnter':
            text = 'waiting to lock %s' % (identity(obj) if obj else 'a monitor')
            if owner is not None:
                holder = threads_by_addr.get(owner.addr)
                text += ', held by "%s"' % (holder.name if holder else identity(owner))
            return text
        if in_wait:
            return 'waiting on %s' % (identity(obj) if obj else identity(monitor))
        return 'parking to wait for %s' % identity(obj)


MONITOR_TABLE_MODULE = 'scala.scalanative.runtime.monitor.MonitorTable$'
LOCK_TAG_MASK, LOCK_TAG_LIGHTWEIGHT, LOCK_TAG_INFLATED = 3, 1, 2


def lock_state(rt, obj):
    '''Who holds the monitor of an object, as (lightweight lock owner, inflated monitor).

    The lock word holds only a state: the owner of a lightweight lock is the
    thread whose lock stack has the object, an inflated monitor is found in
    the monitor table.
    '''
    offset = rt.header_layout.lock_word
    if offset is None or legacy_lock_layout(rt):
        return None, None
    tag = (rt.read_int(obj.addr + offset, 4) or 0) & LOCK_TAG_MASK
    if tag == LOCK_TAG_INFLATED:
        return None, inflated_monitor(rt, obj)
    if tag == LOCK_TAG_LIGHTWEIGHT:
        return lightweight_owner(rt, obj), None
    return None, None


def legacy_lock_layout(rt):
    '''Whether the program predates lightweight locking: its lock word is
    decoded by the formatter of its own release.'''
    legacy = getattr(rt, '_legacy_lock_layout', None)
    if legacy is None:
        prefix = '_SM' + mangle_ident(MONITOR_TABLE_MODULE)
        legacy = (find_symbol_address(rt.target, prefix + 'G4slot') is None
                  and find_symbol_address(rt.target, prefix + 'G8instance') is None)
        rt._legacy_lock_layout = legacy
    return legacy


def lock_stack_holds(rt, lock_stack, obj):
    slots = rt.array(lock_stack.obj('slots')) if lock_stack is not None else None
    if slots is None:
        return False
    top = min(lock_stack.int('top') or 0, slots.length)
    return any(slots.elem_ptr(index) == obj.addr for index in range(top))


def lightweight_owner(rt, obj):
    '''The thread whose lock stack has the object. A virtual thread has a lock
    stack of its own, which it keeps while it is suspended.'''
    for thread in java_threads(rt):
        native = thread.native
        if native is not None and lock_stack_holds(rt, native.obj('lockStack'), obj):
            return thread.thread
    for thread in virtual_threads(rt):
        if lock_stack_holds(rt, thread.obj('_lockStack'), obj):
            return thread
    return None


def inflated_monitor(rt, obj):
    table = module_instance(rt, MONITOR_TABLE_MODULE)
    buckets = rt.array(table.obj('buckets')) if table is not None else None
    if buckets is None:
        return None
    # Boehm keeps the complement of a weak referent, never the address of an object
    hidden = ~obj.addr & ((1 << (8 * rt.ptr_size)) - 1)
    for index in range(buckets.length):
        monitor = rt.object(buckets.elem_ptr(index))
        steps = 0
        while monitor is not None and steps < 4096:
            # The monitor is the weak reference to its object, unless it is static
            referent = (monitor.ptr('staticObject')
                        or monitor.ptr('_gc_modified_referent'))
            if referent in (obj.addr, hidden):
                return monitor
            monitor = monitor.obj('tableNext')
            steps += 1
    return None


def monitor_frames(rt, thread):
    '''What the stack of a thread tells about the monitor it is entering or
    waiting on: whether it is in Object.wait, the object, and its monitor.'''
    obj = monitor = None
    for frame, demangled in scala_frames(thread, 48):
        owner = demangled.owner
        if owner is None:
            continue
        if owner == 'java.lang.Object' and demangled.name == 'wait':
            return True, frame_this(rt, frame) or obj, monitor
        if owner == 'scala.scalanative.runtime.monitor.ObjectMonitor' and monitor is None:
            monitor = frame_this(rt, frame)
        elif owner.startswith('scala.scalanative.runtime.monitor.BasicMonitor') and obj is None:
            # The object is the argument `obj`, `obj$1` in a closure
            for argument in frame.GetVariables(True, False, False, True):
                if (argument.GetName() or '').split('$')[0] == 'obj':
                    obj = rt.object(object_address(argument))
                    break
        elif not _is_runtime_owner(owner) and (obj is not None or monitor is not None):
            break
    return False, obj, monitor


def java_threads(rt):
    '''The platform threads of the program: the main one, then by identifier.'''
    threads = []
    seen = set()

    def add(native):
        if native is None or native.addr in seen:
            return
        seen.add(native.addr)
        thread = native.obj('thread')
        if thread is not None:
            threads.append(JavaThread(rt, thread, native))

    main = module_instance(rt, MAIN_THREAD_MODULE)
    if main is not None:
        context = main.obj('platformCtx')
        native = context.obj('nativeThread') if context is not None else None
        if native is not None:
            add(native)
        else:
            threads.append(JavaThread(rt, main, None))
    registry = module_instance(rt, REGISTRY_MODULE)
    alive = registry.obj('_aliveThreads') if registry is not None else None
    if alive is not None:
        count = len(threads)
        for _, value in _HANDLERS['java.util.concurrent.ConcurrentHashMap'].items(alive):
            add(rt.object(rt.read_ptr(value.addr) or 0))
        threads[count:] = sorted(threads[count:], key=lambda t: t.id or 0)
    return threads


def find_deadlocks(threads, by_addr):
    '''Cycles of threads that each wait for a monitor held by the next one.'''
    waits = {}
    for thread in threads:
        if thread.runtime_state == 'WaitingOnMonitorEnter':
            owner = thread.waits_for()[2]
            if owner is not None and owner.addr in by_addr:
                waits[thread.thread.addr] = owner.addr
    cycles = []
    reported = set()
    for start in waits:
        path = []
        current = start
        while current in waits and current not in path:
            path.append(current)
            current = waits[current]
        if current in path:
            cycle = path[path.index(current):]
            key = frozenset(cycle)
            if key not in reported:
                reported.add(key)
                cycles.append([by_addr[addr] for addr in cycle])
    return cycles


def _append_deadlocks(result, threads, by_addr):
    for cycle in find_deadlocks(threads, by_addr):
        result.AppendMessage('')
        result.AppendMessage('Found a deadlock:')
        for thread in cycle:
            result.AppendMessage('  "%s" is %s' % (thread.name, thread.waiting_line(by_addr)))


def cmd_threads(debugger, args, exe_ctx, result):
    '''sn threads [-b] [-f]
    The Java threads of the program: name, identifier, state, what each one
    waits for and who holds it, and deadlocks. -b: with backtraces, as
    jstack prints them; -f: backtraces with the frames of the runtime.'''
    rt = _runtime(exe_ctx)
    backtraces = full = False
    for arg in args.split():
        if arg in ('-b', '--backtrace'):
            backtraces = True
        elif arg in ('-f', '--full'):
            backtraces = full = True
        else:
            raise CommandError('unknown argument: %s' % arg)
    threads = java_threads(rt)
    if not threads:
        raise CommandError('no Java thread found, has the program started?')
    by_addr = dict((t.thread.addr, t) for t in threads)
    known = set()
    for thread in threads:
        result.AppendMessage(thread.header())
        waiting = thread.waiting_line(by_addr)
        if waiting:
            result.AppendMessage('    - ' + waiting)
        native = thread.lldb_thread
        if native is None:
            continue
        known.add(native.GetThreadID())
        if backtraces:
            append_backtrace(result, native, full)
            result.AppendMessage('')
        else:
            append_where(result, native)
    others = [t for t in rt.process
              if t.GetThreadID() not in known and t.GetThreadID() < CONTINUATION_THREAD_ID]
    if others:
        result.AppendMessage('')
        result.AppendMessage('Threads not started by the program:')
        for thread in others:
            result.AppendMessage('  ' + describe_thread(thread))
    layout = ContinuationsLayout.load(rt)
    suspended = sum(1 for _ in suspended_slots(rt, layout)) if layout is not None else 0
    if suspended:
        result.AppendMessage('')
        result.AppendMessage(
            '%d suspended continuation%s, virtual threads among them: see `sn vthreads`' % (
                suspended, '' if suspended == 1 else 's'))
    _append_deadlocks(result, threads, by_addr)


def cmd_monitors(debugger, args, exe_ctx, result):
    '''sn monitors
    The threads that wait to enter a monitor or wait on one, the object it
    belongs to and the thread that holds it, and deadlocks.'''
    rt = _runtime(exe_ctx)
    threads = java_threads(rt)
    by_addr = dict((t.thread.addr, t) for t in threads)
    found = False
    for thread in threads:
        if thread.runtime_state != 'WaitingOnMonitorEnter' and not thread.in_object_wait():
            continue
        found = True
        waiting = thread.waiting_line(by_addr) or 'waiting for a monitor that could not be found'
        result.AppendMessage('"%s" #%s is %s' % (thread.name, thread.id, waiting))
    if not found:
        result.AppendMessage('No thread waits for a monitor.')
    _append_deadlocks(result, threads, by_addr)


# ----- GC -----

def _global_variable(target, name):
    value = target.FindFirstGlobalVariable(name)
    return value if value.IsValid() else None


def _member(value, *path):
    for name in path:
        if value is None or not value.IsValid():
            return None
        value = value.GetChildMemberWithName(name)
    return value if value is not None and value.IsValid() else None


def _unsigned(value, default=0):
    return value.GetValueAsUnsigned(default) if value is not None else default


def mutator_threads(rt):
    '''The threads registered with the garbage collector, None when unknown.'''
    head = _global_variable(rt.target, 'mutatorThreads')
    if head is None:
        return None
    mutators = []
    node = head
    while node is not None and node.GetValueAsUnsigned(0) and len(mutators) < 4096:
        mutator = _member(node, 'value')
        if mutator is None or not mutator.GetValueAsUnsigned(0):
            break
        mutators.append(mutator)
        node = _member(node, 'next')
    return mutators


def cmd_gc(debugger, args, exe_ctx, result):
    '''sn gc
    State of the garbage collector: the heap, whether a collection is
    stopping the threads, and for each thread whether it runs Scala code
    and has reached a safepoint.'''
    rt = _runtime(exe_ctx)
    target = rt.target
    mutators = mutator_threads(rt)
    if mutators is None:
        raise CommandError(
            'no garbage collector state found: it is only known for Immix and Commix '
            'built with debug metadata')
    heap = _global_variable(target, 'heap')
    if heap is not None:
        start = _unsigned(_member(heap, 'heapStart'))
        size = _unsigned(_member(heap, 'heapSize'))
        limit = _unsigned(_member(heap, 'maxHeapSize'))
        line = 'Heap: %.1f MB' % (size / 1048576.0)
        if limit:
            line += ' of at most %.1f MB' % (limit / 1048576.0)
        if start:
            line += ', at 0x%x' % start
        result.AppendMessage(line)
    stop = _global_variable(target, 'Synchronizer_stopThreads')
    stopping = bool(_unsigned(stop)) if stop is not None else False
    result.AppendMessage('Collection in progress: %s' % (
        'yes, threads are being stopped' if stopping else 'no'))

    stacks = []
    for thread in rt.process:
        frame = thread.GetFrameAtIndex(0)
        stacks.append((frame.GetSP() if frame.IsValid() else 0, thread))
    java_by_os_id = dict((t.os_id, t) for t in java_threads(rt) if t.os_id)

    result.AppendMessage('Threads known to the collector: %d' % len(mutators))
    stuck = 0
    for mutator in mutators:
        managed = _unsigned(_member(mutator, 'state')) == 0
        waiting = bool(_unsigned(_member(mutator, 'isWaiting')))
        info = _member(mutator, 'threadInfo')
        low = _unsigned(_member(info, 'stackBottom'))
        high = _unsigned(_member(info, 'stackTop'))
        if low > high:
            low, high = high, low
        owner = None
        for sp, thread in stacks:
            if low and low <= sp <= high:
                owner = thread
                break
        if owner is None:
            name = 'thread with stack 0x%x-0x%x' % (low, high)
        else:
            java = java_by_os_id.get(owner.GetThreadID())
            name = '"%s", thread #%d' % (java.name, owner.GetIndexID()) if java \
                else 'thread #%d' % owner.GetIndexID()
        state = 'runs Scala code' if managed else 'in native code or blocked'
        at_safepoint = waiting or not managed
        line = '  %s: %s' % (name, state)
        if stopping:
            line += ', at a safepoint' if at_safepoint else ', NOT at a safepoint'
            stuck += 0 if at_safepoint else 1
        result.AppendMessage(line)
    if stopping and stuck:
        result.AppendMessage(
            '%d thread%s the collection waits for: a loop without a call or an allocation, '
            'or native code called without @blocking' % (stuck, '' if stuck == 1 else 's'))


# ----- Objects -----

def cmd_obj(debugger, args, exe_ctx, result):
    '''sn obj <address or path>
    Describes an object: its class and superclasses, its size, who holds
    its monitor and its fields. Takes an address, as shown for a reference,
    or a path as `sn print` does.'''
    rt = _runtime(exe_ctx)
    spec = args.strip()
    if not spec:
        raise CommandError('usage: sn obj <address or path>')
    try:
        addr = int(spec, 16) if spec.lower().startswith('0x') else None
    except ValueError:
        addr = None
    if addr is None:
        addr = object_address(evaluate_path(_require_frame(exe_ctx), spec))
    if not addr:
        raise CommandError('%s is null' % spec)
    obj = rt.object(addr)
    if obj is None:
        raise CommandError('there is no object at 0x%x' % addr)
    info = obj.info
    result.AppendMessage('0x%x: %s' % (addr, rt.summary(addr)))
    lineage = [rt.class_name(parent) or '?' for parent in reversed(rt.superclasses(info.rtti))]
    line = 'class %s' % info.name
    if lineage:
        line += ' extends ' + ' extends '.join(lineage)
    result.AppendMessage(line)
    array = rt.array(obj)
    if array is not None:
        size = rt.array_layout.size + array.length * array.stride
        result.AppendMessage('size: %d bytes, %d elements' % (size, array.length))
    else:
        offset = rt.class_layout.size
        size = rt.read_int(info.rtti + offset, 4) if offset is not None else None
        if size:
            result.AppendMessage('size: %d bytes' % size)
    light_owner, monitor = lock_state(rt, obj)
    owner = light_owner or (monitor.obj('ownerThread') if monitor is not None else None)
    if owner is not None:
        result.AppendMessage('monitor: held by "%s"%s' % (
            owner.string('name') or '?',
            '' if monitor is None else ', inflated at 0x%x' % monitor.addr))
    elif monitor is not None:
        result.AppendMessage('monitor: not held, inflated at 0x%x' % monitor.addr)
    elif rt.header_size >= 2 * rt.ptr_size and legacy_lock_layout(rt):
        lock_word = rt.read_ptr(obj.addr + rt.ptr_size) or 0
        if lock_word:
            result.AppendMessage('monitor: lock word 0x%x of an older runtime, '
                                 'decoded by the formatter of its release' % lock_word)
    # The fields themselves, not the elements the summary shows
    handler = info.handler if array is not None else _DEFAULT_HANDLER
    slots = iter(handler.children(obj))
    for slot in itertools.islice(slots, 64):
        if slot.type is not None:
            result.AppendMessage('  %s = %s' % (slot.name, rt.slot_summary(slot.addr, slot.type, 1)))
    more = array.length - 64 if array is not None else sum(1 for _ in slots)
    if more > 0:
        result.AppendMessage('  ... %d more' % more)


register_command(cmd_threads, 'threads')
register_command(cmd_monitors, 'monitors')
register_command(cmd_gc, 'gc')
register_command(cmd_obj, 'obj')


# ----- Continuations and virtual threads -----
# A suspended continuation keeps its frames on a stack of its own, which no
# thread of the system runs: a debugger does not see it. The runtime describes
# where these stacks are, see `ContinuationsDebugInfo` in delimcc_oneshot.c.

CONTINUATIONS_DEBUG_INFO = 'scalanative_continuations_debug_info'
CONTINUATIONS_DEBUG_VERSION = 1
VIRTUAL_THREAD_CLASS = 'java.lang.VirtualThread'
VIRTUAL_THREAD_LOOP = 'java.lang.VirtualThread$RunLoop'
# Shown as threads of the debugger; `sn vthreads` lists all of them
MAX_CONTINUATION_THREADS = 256
# First identifier of the threads standing for continuations
CONTINUATION_THREAD_ID = 0x5ca1a00000000

_VIRTUAL_THREAD_STATES = {
    0: 'NEW', 1: 'STARTED', 2: 'RUNNABLE', 3: 'RUNNING', 4: 'PARKING', 5: 'PARKED',
    6: 'PINNED', 7: 'TIMED_PARKING', 8: 'TIMED_PARKED', 9: 'TIMED_PINNED',
    10: 'UNPARKED', 11: 'YIELDING', 12: 'YIELDED', 13: 'BLOCKING', 14: 'WAITING',
    15: 'TIMED_WAITING', 16: 'UNBLOCKED', 17: 'BLOCKING', 18: 'BLOCKED',
    99: 'TERMINATED',
}

_DEBUG_INFO_FIELDS = (
    'block_next', 'block_used', 'block_slots', 'slot_size', 'slot_capture',
    'slot_captured', 'stack_top', 'stack_bottom', 'stack_next',
    'switch_frame_size', 'frame_pc', 'frame_fp')


class ContinuationsLayout(object):
    '''The description the runtime gives of its continuation stacks.'''

    @staticmethod
    def load(rt):
        '''Read anew every time: while the program is being loaded the
        pointer in the description is not relocated yet.'''
        addr = find_symbol_address(rt.target, CONTINUATIONS_DEBUG_INFO)
        if addr is None:
            return None
        pointer = 'Q' if rt.ptr_size == 8 else 'I'
        fmt = '<II' + pointer + '%dI' % len(_DEBUG_INFO_FIELDS)
        data = rt.read_bytes(addr, struct.calcsize(fmt))
        if data is None or len(data) != struct.calcsize(fmt):
            return None
        values = struct.unpack(fmt, data)
        layout = ContinuationsLayout()
        layout.version, layout.slots_per_block, layout.slots = values[:3]
        for name, value in zip(_DEBUG_INFO_FIELDS, values[3:]):
            setattr(layout, name, value)
        return layout if layout.version == CONTINUATIONS_DEBUG_VERSION else None


class ParkedStack(object):
    '''One stack of a suspended continuation, with the registers to unwind it.'''

    def __init__(self, rt, layout, saved_sp, bottom):
        self.saved_sp = saved_sp
        self.bottom = bottom
        ps = rt.ptr_size
        self.pc = rt.read_ptr(saved_sp + layout.frame_pc * ps) or 0
        self.fp = rt.read_ptr(saved_sp + layout.frame_fp * ps) or 0
        self.sp = saved_sp + layout.switch_frame_size
        self.valid = self.pc != 0 and saved_sp < bottom
        if self.valid and is_arm64(rt.target):
            self._skip_switch_frame(rt)

    def _skip_switch_frame(self, rt):
        '''Starts from the caller of the function that switched stacks.

        LLDB derives how to unwind the first frame from its instructions, and
        gets it wrong for a function that loads another stack pointer in its
        middle. Where functions keep frame records, as they do on AArch64,
        the record of that function leads to its caller.
        '''
        ps = rt.ptr_size
        if not self.sp <= self.fp < self.bottom or self.fp % ps:
            return
        caller_fp = rt.read_ptr(self.fp)
        return_address = rt.read_ptr(self.fp + ps)
        if not return_address or caller_fp is None:
            return
        if caller_fp and not self.fp < caller_fp <= self.bottom:
            return
        address = rt.target.ResolveLoadAddress(return_address)
        if not address.IsValid() or not address.GetSection().IsValid():
            return
        if not address.GetFunction().IsValid() and not address.GetSymbol().IsValid():
            return
        self.pc, self.sp, self.fp = return_address, self.fp + 2 * ps, caller_fp


def virtual_thread_label(thread):
    '''A virtual thread by what never changes of it: its name and identifier.'''
    return 'virtual "%s" #%s' % (thread.string('name') or '', thread.int('tid'))


def virtual_thread_state(thread):
    return _VIRTUAL_THREAD_STATES.get(thread.int('state'), '?')


def continuation_thread_id(capture, index):
    '''The identifier, as a thread of the debugger, of a stack of a suspended
    continuation. Captures are numbered: it stands for the same stack at every
    stop, and for no other one later.'''
    return CONTINUATION_THREAD_ID + ((capture & 0xffffffffff) << 6) + index


class Continuation(object):
    '''A suspended continuation: its stacks, the innermost first.'''

    def __init__(self, capture, stacks, thread, label):
        self.capture = capture
        self.stacks = stacks
        # The java.lang.VirtualThread that runs on it, if any
        self.thread = thread
        self.label = label

    def describe(self):
        if self.thread is None:
            return 'continuation'
        return '%s %s' % (self.label, virtual_thread_state(self.thread))


def suspended_slots(rt, layout):
    '''Where the suspended continuations are, as (slot, identifier of the
    capture, the first of its stacks).'''
    ps = rt.ptr_size
    size = layout.block_slots + layout.slots_per_block * layout.slot_size

    def word(data, offset, width=ps):
        return int.from_bytes(data[offset:offset + width], 'little')

    block = rt.read_ptr(layout.slots)
    for _ in range(1 << 20):
        data = rt.read_bytes(block, size) if block else None
        if data is None or len(data) != size:
            return
        for index in range(min(word(data, layout.block_used), layout.slots_per_block)):
            offset = layout.block_slots + index * layout.slot_size
            capture = word(data, offset + layout.slot_capture, 8)
            if capture:
                yield block + offset, capture, word(data, offset + layout.slot_captured)
        block = word(data, layout.block_next)


def suspended_continuations(rt, layout):
    '''The continuations waiting to be resumed, one at a time.'''
    known = rt.continuations
    seen = set()
    for slot, capture, node in suspended_slots(rt, layout):
        stacks = []
        while node and len(stacks) < 64:
            top = rt.read_ptr(node + layout.stack_top)
            bottom = rt.read_ptr(node + layout.stack_bottom)
            if not top or not bottom:
                break
            stack = ParkedStack(rt, layout, top, bottom)
            if stack.valid:
                stacks.append(stack)
            node = rt.read_ptr(node + layout.stack_next)
        if not stacks:
            continue
        # The thread of a continuation does not change while it is suspended
        key = (slot, capture)
        seen.add(key)
        if key not in known:
            thread = _virtual_thread_of(rt, stacks[-1])
            known[key] = thread, virtual_thread_label(thread) if thread is not None else None
        yield Continuation(capture, stacks, *known[key])
    # Every one has been seen: the others have been resumed
    for key in [key for key in known if key not in seen]:
        del known[key]


def _virtual_thread_of(rt, stack):
    '''The virtual thread whose frames are on the outermost stack of a continuation.'''
    rtti = find_symbol_address(rt.target, '_SM%sG4type' % mangle_ident(VIRTUAL_THREAD_CLASS))
    if rtti is None:
        return None
    ps = rt.ptr_size
    size = min(stack.bottom - stack.saved_sp, 4096)
    data = rt.read_bytes(stack.bottom - size, size) or b''
    seen = set()
    # The frames that run the thread are the outermost ones
    for offset in range(len(data) - ps, -1, -ps):
        word = int.from_bytes(data[offset:offset + ps], 'little')
        if word < 0x1000 or word % ps or word in seen:
            continue
        if stack.saved_sp <= word <= stack.bottom:
            continue
        seen.add(word)
        if rt.read_rtti(word) == rtti:
            return rt.object(word)
    return None


def mounted_virtual_threads(rt):
    '''Virtual threads running on a thread of the debugger, as (thread, object).'''
    mounted = []
    for thread in rt.process:
        if thread.GetThreadID() >= CONTINUATION_THREAD_ID:
            continue
        for frame, demangled in scala_frames(thread, 96):
            obj = None
            if demangled.owner == VIRTUAL_THREAD_CLASS:
                obj = frame_this(rt, frame)
            elif demangled.owner == VIRTUAL_THREAD_LOOP:
                # The outermost frames: the only ones while it runs its own code
                loop = frame_this(rt, frame)
                obj = loop.obj('vt') if loop is not None else None
            if obj is not None:
                mounted.append((thread, obj))
                break
    return mounted


def virtual_threads(rt):
    '''The mounted virtual threads, then the suspended ones.'''
    for _, obj in mounted_virtual_threads(rt):
        yield obj
    layout = ContinuationsLayout.load(rt)
    if layout is not None:
        for continuation in itertools.islice(suspended_continuations(rt, layout), 4096):
            if continuation.thread is not None:
                yield continuation.thread


# --- as threads of the debugger

def _register(name, offset, number, generic=None, alt=None, bits=64):
    info = {'name': name, 'bitsize': bits, 'offset': offset, 'encoding': 'uint',
            'format': 'hex', 'set': 0, 'gcc': number, 'dwarf': number}
    if generic:
        info['generic'] = generic
    if alt:
        info['alt-name'] = alt
    return info


def _arm64_registers():
    registers = []
    for i in range(29):
        registers.append(_register('x%d' % i, i * 8, i, 'arg%d' % (i + 1) if i < 8 else None))
    registers.append(_register('fp', 29 * 8, 29, 'fp', 'x29'))
    registers.append(_register('lr', 30 * 8, 30, 'lr', 'x30'))
    registers.append(_register('sp', 31 * 8, 31, 'sp'))
    registers.append(_register('pc', 32 * 8, 32, 'pc'))
    registers.append(_register('cpsr', 33 * 8, 33, 'flags', bits=32))
    return registers


def _x86_64_registers():
    names = (('rax', 0, None), ('rbx', 3, None), ('rcx', 2, 'arg4'), ('rdx', 1, 'arg3'),
             ('rdi', 5, 'arg1'), ('rsi', 4, 'arg2'), ('rbp', 6, 'fp'), ('rsp', 7, 'sp'),
             ('r8', 8, 'arg5'), ('r9', 9, 'arg6'), ('r10', 10, None), ('r11', 11, None),
             ('r12', 12, None), ('r13', 13, None), ('r14', 14, None), ('r15', 15, None),
             ('rip', 16, 'pc'), ('rflags', 49, 'flags'))
    return [_register(name, index * 8, number, generic)
            for index, (name, number, generic) in enumerate(names)]


def _register_layout(target):
    '''Register descriptions, and the names of pc, sp and fp among them.'''
    if is_arm64(target):
        return _arm64_registers(), ('pc', 'sp', 'fp')
    if target.GetTriple().startswith('x86_64'):
        return _x86_64_registers(), ('rip', 'rsp', 'rbp')
    return None, None


class ContinuationThreads(object):
    '''Operating system plug-in of LLDB: every stack of a suspended
    continuation is a thread, with a backtrace and variables like any other.
    A virtual thread that is not mounted is one of them.'''

    def __init__(self, process):
        self.process = process
        self.registers, self.special = _register_layout(process.GetTarget())
        self.stacks = {}

    def create_thread(self, tid, context):
        return None

    def get_register_info(self):
        if self.registers is None:
            return None
        return {'sets': ['General Purpose Registers'], 'registers': self.registers}

    def get_thread_info(self):
        self.stacks = {}
        threads = []
        try:
            if self.registers is None or self.process.GetState() != lldb.eStateStopped:
                return threads
            rt = runtime_for(self.process.GetTarget())
            layout = ContinuationsLayout.load(rt) if rt is not None else None
            if layout is None:
                return threads
            for continuation in suspended_continuations(rt, layout):
                if len(threads) >= MAX_CONTINUATION_THREADS:
                    break
                name = continuation.describe()
                for index, stack in enumerate(continuation.stacks):
                    tid = continuation_thread_id(continuation.capture, index)
                    self.stacks[tid] = stack
                    threads.append({
                        'tid': tid,
                        'name': name if index == 0 else '%s, outer stack %d' % (name, index),
                        'queue': '', 'state': 'stopped', 'stop_reason': 'none'})
        except Exception as e:
            log.exception('%s', e)
        return threads

    def get_register_data(self, tid):
        stack = self.stacks.get(tid)
        if stack is None or self.registers is None:
            return None
        pc, sp, fp = self.special
        values = {pc: stack.pc, sp: stack.sp, fp: stack.fp}
        data = bytearray()
        for register in self.registers:
            # Every register has a slot of 8 bytes, see the offsets above
            data += values.get(register['name'], 0).to_bytes(8, 'little')
        return bytes(data)


def _plugin_path(debugger):
    return (setting(debugger, 'target.process.python-os-plugin-path') or '').strip().strip('"')


def continuation_threads_enabled(debugger):
    path = _plugin_path(debugger)
    return bool(path) and os.path.realpath(path) == _script_path()


def _script_path():
    path = os.path.realpath(__file__)
    return path[:-1] if path.endswith('.pyc') else path


def enable_continuation_threads(debugger, enabled=True, replace=False):
    '''Shows suspended continuations as threads, or stops doing so. The
    plug-in of someone else is left alone unless it is to be replaced; False
    when that is why they are not shown.'''
    # LLDB loads this file again as the plug-in, which runs its initialization
    # again: nothing to do when it is already set
    if continuation_threads_enabled(debugger) == enabled:
        return True
    if enabled and _plugin_path(debugger) and not replace:
        return False
    instance = debugger.GetInstanceName()
    # The plug-in only knows about continuations, not about every thread
    lldb.SBDebugger.SetInternalVariable(
        'target.process.plugin-reports-all-threads', 'false', instance)
    if enabled:
        lldb.SBDebugger.SetInternalVariable(
            'target.process.python-os-plugin-path', _script_path(), instance)
    else:
        # A path cannot be set to nothing
        debugger.HandleCommand('settings clear target.process.python-os-plugin-path')
    return True


def cmd_vthreads(debugger, args, exe_ctx, result):
    '''sn vthreads [on | off]
    Virtual threads and other continuations: the ones mounted on a thread,
    and the suspended ones with the frame they wait in. `on` and `off`
    control whether suspended ones also appear as threads of the debugger,
    which they do by default: `thread list`, `bt` and `frame variable` then
    work on them.'''
    option = args.strip()
    if option in ('on', 'off'):
        # Asked for by name: in place of another plug-in, if there is one
        enable_continuation_threads(debugger, option == 'on', replace=True)
        result.AppendMessage('suspended continuations are %s as threads' % (
            'shown' if option == 'on' else 'no longer shown'))
        return
    if option:
        raise CommandError('usage: sn vthreads [on | off]')
    rt = _runtime(exe_ctx)
    for thread, obj in mounted_virtual_threads(rt):
        result.AppendMessage('%s %s, mounted on thread #%d' % (
            virtual_thread_label(obj), virtual_thread_state(obj), thread.GetIndexID()))
    layout = ContinuationsLayout.load(rt)
    if layout is None:
        raise CommandError(
            'the program does not describe its continuations: it was built with an older '
            'or newer Scala Native, or without continuations')
    total = sum(1 for _ in suspended_slots(rt, layout))
    by_tid = dict((thread.GetThreadID(), thread) for thread in rt.process)
    shown = 0
    for continuation in itertools.islice(suspended_continuations(rt, layout), 4096):
        shown += 1
        line = continuation.describe() + ', suspended'
        native = by_tid.get(continuation_thread_id(continuation.capture, 0))
        if native is None:
            result.AppendMessage(line)
            continue
        result.AppendMessage('%s, thread #%d' % (line, native.GetIndexID()))
        append_where(result, native)
    if total > shown:
        result.AppendMessage('... %d more' % (total - shown))
    if not total:
        result.AppendMessage('No continuation is suspended.')
    elif not continuation_threads_enabled(debugger):
        result.AppendMessage('`sn vthreads on` shows them as threads, with backtraces.')


register_command(cmd_vthreads, 'vthreads')


# The name under which LLDB looks for the operating system plug-in of a file
OperatingSystemPlugIn = ContinuationThreads


def initialize_category(debugger):
    category = debugger.CreateCategory('Scala')
    category.SetEnabled(True)
    if hasattr(lldb, 'eFormatterMatchCallback'):
        specifier = lldb.SBTypeNameSpecifier(MODULE + '.matches_scala_object',
                                             lldb.eFormatterMatchCallback)
    else:
        # Older LLDB cannot ask: match by the shape of fully qualified names.
        specifier = lldb.SBTypeNameSpecifier(
            r'^[A-Za-z_$][\w$]*([.][\w$]+)+(\[.*\])?( \*)?$', True)

    summary = lldb.SBTypeSummary.CreateWithFunctionName(MODULE + '.object_summary')
    summary.SetOptions(lldb.eTypeOptionCascade)
    category.AddTypeSummary(specifier, summary)

    synthetic = lldb.SBTypeSynthetic.CreateWithClassName(MODULE + '.ScalaObjectProvider')
    synthetic.SetOptions(lldb.eTypeOptionCascade)
    category.AddTypeSynthetic(specifier, synthetic)

    # An 8-bit integer is otherwise shown as a C character
    category.AddTypeFormat(lldb.SBTypeNameSpecifier('scala.Byte'),
                           lldb.SBTypeFormat(lldb.eFormatDecimal))


def __lldb_init_module(debugger, internal_dict):
    initialize_category(debugger)
    install_frame_formats(debugger)
    install_step_filters(debugger)
    install_stop_hook(debugger)
    enable_continuation_threads(debugger)
    # `sn vthreads on` makes LLDB load this file again, and a command replaced
    # while it runs is freed under it: LLDB 18 then ends with the program.
    # The one that runs looks its function up by name, so the next call is to
    # the new one
    if not _commands_running:
        # Before LLDB 14 there is no `-o`, a command is always replaced
        interpreter = debugger.GetCommandInterpreter()
        result = lldb.SBCommandReturnObject()
        for overwrite in ('-o ', ''):
            interpreter.HandleCommand('command script add %s-f %s.sn_command sn' % (
                overwrite, MODULE), result)
            if result.Succeeded():
                break
        else:
            log.warning('the `sn` command was not added: %s', result.GetError())
