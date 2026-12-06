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

import logging
import struct
import sys

import lldb

log = logging.getLogger(__name__)

MODULE = __name__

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


class Truncated(Exception):
    pass


class SummaryBuilder(object):
    '''Joins the summaries of elements until the summary gets too long.'''

    def __init__(self, prefix, suffix=')', separator=', ', limit=MAX_SUMMARY_ELEMENTS):
        self.prefix = prefix
        self.suffix = suffix
        self.separator = separator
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
        self.length += len(text) + len(self.separator)
        return True

    def result(self, total=None):
        '''`total` is the number of elements, when known.'''
        parts = list(self.parts)
        if total is not None and total > len(parts):
            parts.append('... %d more' % (total - len(parts)))
        elif total is None and self.full:
            parts.append('...')
        return self.prefix + self.separator.join(parts) + self.suffix


# ----- Runtime model -----

OBJECT_HEADER = 'scala.scalanative.runtime.ObjectHeader'
ARRAY_HEADER = 'scala.scalanative.runtime.ArrayHeader'
CLASS_RTTI_SYMBOL = '_SM15java.lang.ClassG4type'

# Runtime array classes: kind of the elements, as named in `scala.Array[kind]`.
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

_BASIC_TYPES = {
    'bool': lldb.eBasicTypeBool, 'char': lldb.eBasicTypeChar16,
    'byte': lldb.eBasicTypeSignedChar, 'short': lldb.eBasicTypeShort,
    'int': lldb.eBasicTypeInt, 'long': lldb.eBasicTypeLongLong,
    'float': lldb.eBasicTypeFloat, 'double': lldb.eBasicTypeDouble,
}


class Field(object):
    __slots__ = ('name', 'full_name', 'type', 'offset', 'owner')

    def __init__(self, name, full_name, sbtype, offset, owner):
        self.name = name
        self.full_name = full_name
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
        self.simple_name = simple_class_name(name)
        self.array_kind = _ARRAY_CLASSES.get(name)
        self.fields = []
        self.by_name = {}
        # This class, its superclasses and the traits they implement
        self.ancestors = [name]
        self.type = None
        self._resolve_type()
        self.is_product = 'scala.Product' in self.ancestors
        self.is_module = name.endswith('$') and not name.endswith('$$')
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
        seen = set()
        self._collect(sbtype, seen)
        for name in self.ancestors:
            seen.add(name)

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
            field = Field(short, full_name, member.GetType(), member.GetOffsetInBytes(), name)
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

    def slot(self, index, name=None):
        fmt = lldb.eFormatDecimal if self.kind == 'byte' else None
        return Slot(name or '[%d]' % index, self.elem_addr(index), self.elem_type, fmt)

    def slots(self, start=0, end=None):
        end = self.length if end is None else min(end, self.length)
        return [self.slot(i) for i in range(start, min(end, start + MAX_CHILDREN))]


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

        self.class_layout = layout = Layout()
        layout.name = layout.lineage = layout.superclass_count = None
        self._offsets(class_type, layout, {
            'name': 'name', 'className': 'name', 'lineage': 'lineage',
            'superclassCount': 'superclass_count'})

        self.string_layout = layout = Layout()
        layout.value = layout.offset = layout.count = None
        self._offsets(string_type, layout, {'value': 'value', 'offset': 'offset', 'count': 'count'})

        self.array_layout = layout = Layout()
        layout.length = self.header_size
        layout.stride = self.header_size + 4
        layout.size = self.header_size + 8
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
        if self._class_rtti is None:
            self._class_rtti = 0
            for context in self.target.FindSymbols(CLASS_RTTI_SYMBOL):
                addr = context.GetSymbol().GetStartAddress().GetLoadAddress(self.target)
                if addr != lldb.LLDB_INVALID_ADDRESS:
                    self._class_rtti = addr
                    break
        return self._class_rtti

    def is_rtti(self, addr):
        '''Every runtime type information is an instance of `java.lang.Class`.'''
        cls = self.read_ptr(addr)
        if not cls:
            return False
        expected = self.class_rtti
        if expected:
            return cls == expected
        return self.read_ptr(cls) == cls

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
        rtti = self.read_ptr(addr)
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
        length = min(count, limit)
        data = self.read_bytes(value + self.array_layout.size + (offset or 0) * 2, length * 2)
        if data is None:
            return None
        text = data.decode('utf-16-le', 'replace')
        if count > limit:
            text += u'...'
        return text

    # --- summaries

    def summary(self, addr, depth=0):
        '''The summary of the object an address refers to.'''
        if not addr:
            return 'null'
        obj = self.object(addr)
        if obj is None:
            return '0x%x' % addr
        if depth > MAX_SUMMARY_DEPTH:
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
        if len(_runtimes) > 16:
            _runtimes.clear()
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
        return [Slot(f.name, obj.addr + f.offset, f.type) for f in obj.info.fields]

    def has_children(self, obj):
        return len(obj.info.fields) > 0


class LeafHandler(ObjectHandler):
    '''Objects fully described by their summary.'''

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
        chars = rt.array(target.ptr('value'))
        count = target.int('count') or 0
        text = u''
        if chars is not None and count > 0:
            length = min(count, chars.length, MAX_STRING_LENGTH)
            data = rt.read_bytes(chars.data, length * 2)
            text = data.decode('utf-16-le', 'replace') if data else u''
            if count > length:
                text += u'...'
        return '%s(%s)' % (obj.info.simple_name, quote_string(text))


class BoxHandler(LeafHandler):
    '''java.lang.Integer and the other boxed primitives.'''
    requires = (('_value', 'value'),)

    def summary(self, obj, depth):
        return obj.summary_of(depth, '_value', 'value')


class UnsignedHandler(LeafHandler):
    '''scala.scalanative.unsigned.UInt and its siblings.'''
    requires = (('underlyingValue', 'underlying'),)

    def summary(self, obj, depth):
        field = obj.field('underlyingValue', 'underlying')
        if field is None:
            return obj.info.simple_name
        size = field.type.GetByteSize()
        value = obj.rt.read_int(obj.addr + field.offset, size, signed=False)
        return '<unavailable>' if value is None else str(value)


class UnitHandler(LeafHandler):
    def summary(self, obj, depth):
        return '()'


class ClassHandler(ObjectHandler):
    def summary(self, obj, depth):
        name = obj.rt.class_name(obj.addr)
        return 'class %s' % name if name else 'class'


class ThrowableHandler(ObjectHandler):
    def summary(self, obj, depth):
        message = obj.ptr('s')
        if not message:
            return obj.info.name
        return '%s: %s' % (obj.info.name, obj.rt.read_string(message) or '')


class EnumHandler(ObjectHandler):
    '''java.lang.Enum, also the base of Scala 3 enums compiled as Java enums.'''

    def summary(self, obj, depth):
        name = obj.ptr('_name')
        text = obj.rt.read_string(name) if name else None
        return text if text else obj.info.simple_name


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


class SequenceHandler(ObjectHandler):
    '''Collections shown as a sequence of elements.

    Subclasses yield the element slots; `size` returns the number of elements
    when it is known without walking the collection.
    '''
    name = None

    def elements(self, obj):
        return iter(())

    def size(self, obj):
        return None

    def display_name(self, obj):
        return self.name or obj.info.simple_name

    def summary(self, obj, depth):
        rt = obj.rt
        builder = SummaryBuilder(self.display_name(obj) + '(')
        shown = 0
        complete = True
        for slot in self.elements(obj):
            if not builder.add(rt.slot_summary(slot.addr, slot.type, depth + 1)):
                complete = False
                break
            shown += 1
        total = None if complete else self.size(obj)
        return builder.result(total)

    def children(self, obj):
        slots = []
        for index, slot in enumerate(self.elements(obj)):
            if index >= MAX_CHILDREN:
                break
            slot.name = '[%d]' % index
            slots.append(slot)
        return slots

    def has_children(self, obj):
        for _ in self.elements(obj):
            return True
        return False


class MapHandler(ObjectHandler):
    '''Collections shown as key -> value pairs; subclasses yield pairs of slots.'''
    name = None

    def entries(self, obj):
        return iter(())

    def size(self, obj):
        return None

    def display_name(self, obj):
        return self.name or obj.info.simple_name

    def summary(self, obj, depth):
        rt = obj.rt
        builder = SummaryBuilder(self.display_name(obj) + '(')
        complete = True
        for key, value in self.entries(obj):
            text = '%s -> %s' % (rt.slot_summary(key.addr, key.type, depth + 1),
                                 rt.slot_summary(value.addr, value.type, depth + 1))
            if not builder.add(text):
                complete = False
                break
        return builder.result(None if complete else self.size(obj))

    def children(self, obj):
        rt = obj.rt
        slots = []
        for index, (key, value) in enumerate(self.entries(obj)):
            if index >= MAX_CHILDREN:
                break
            value.name = '[%s]' % rt.slot_summary(key.addr, key.type, MAX_SUMMARY_DEPTH)
            slots.append(value)
        return slots

    def has_children(self, obj):
        for _ in self.entries(obj):
            return True
        return False


class ArrayHandler(SequenceHandler):
    name = 'Array'

    def elements(self, obj):
        array = obj.rt.array(obj)
        return iter(array.slots()) if array else iter(())

    def size(self, obj):
        array = obj.rt.array(obj)
        return array.length if array else None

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

    def elements(self, obj):
        array, size = self._view(obj)
        return iter(array.slots(0, size)) if array else iter(())

    def size(self, obj):
        return self._view(obj)[1]


class ListHandler(SequenceHandler):
    '''scala.collection.immutable.List'''
    name = 'List'
    requires = (('head',), ('next', 'tl'))

    def elements(self, obj):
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
        arrays = []
        prefix = rt.array(obj.ptr('prefix1'))
        if prefix is not None:
            arrays.append(prefix)
        # Vector2: prefix1, data2 (an array of arrays), suffix1
        data2 = rt.array(obj.ptr('data2'))
        if data2 is not None:
            for i in range(data2.length):
                inner = rt.array(data2.elem_ptr(i))
                if inner is not None:
                    arrays.append(inner)
        suffix = rt.array(obj.ptr('suffix1'))
        if suffix is not None:
            arrays.append(suffix)
        return arrays

    def _is_deep(self, obj):
        # Vector3 and wider also keep prefix2, data3, ... which are not walked
        return obj.has('prefix2') or obj.has('data3')

    def elements(self, obj):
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

    def elements(self, obj):
        for index in range(1, 5):
            slot = obj.slot('elem%d' % index)
            if slot is None:
                return
            yield slot


class SmallMapHandler(MapHandler):
    '''scala.collection.immutable.Map.Map1 to Map4'''
    name = 'Map'
    requires = (('key1',), ('value1',))

    def entries(self, obj):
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
    the end, in reverse order.
    '''
    payload_width = 1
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
            for slot in VECTOR.elements(collisions):
                if budget[0] <= 0:
                    return
                budget[0] -= 1
                if self.payload_width == 1:
                    yield (slot,)
                else:
                    pair = rt.object(rt.read_ptr(slot.addr) or 0)
                    if pair is not None and pair.has('_1') and pair.has('_2'):
                        yield pair.slot('_1'), pair.slot('_2')

    def _root(self, obj):
        return obj.obj('rootNode')

    def size(self, obj):
        root = self._root(obj)
        return root.int('size') if root is not None else 0


class HashSetHandler(TrieHandlerMixin, SequenceHandler):
    name = 'HashSet'
    payload_width = 1

    def elements(self, obj):
        root = self._root(obj)
        if root is None:
            return
        for (slot,) in self._walk(root, [MAX_CHILDREN]):
            yield slot


class HashMapHandler(TrieHandlerMixin, MapHandler):
    name = 'HashMap'
    payload_width = 2

    def entries(self, obj):
        root = self._root(obj)
        if root is None:
            return
        for key, value in self._walk(root, [MAX_CHILDREN]):
            yield key, value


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
    def elements(self, obj):
        for node in self._nodes(obj):
            slot = node.slot(*self.key)
            if slot is not None:
                yield slot


class ChainedMapHandler(ChainedTableMixin, MapHandler):
    def entries(self, obj):
        for node in self._nodes(obj):
            key = node.slot(*self.key)
            value = node.slot(*self.value)
            if key is not None and value is not None:
                yield key, value


class RangeHandler(LeafHandler):
    requires = (('start',), ('end',))

    def summary(self, obj, depth):
        start, end, step = obj.int('start'), obj.int('end'), obj.int('step')
        if start is None or end is None:
            return 'Range'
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
        'HashMap', ('_key', 'key'), ('_value', 'value'), ('_next', 'next')),
    'scala.collection.mutable.HashSet': ChainedSetHandler(
        'HashSet', ('_key', 'key'), None, ('_next', 'next')),
    'java.util.ArrayList': ArrayBackedHandler('ArrayList', ('inner',), ('_size',)),
    'java.util.HashMap': ChainedMapHandler('HashMap', ('key',), ('value',)),
    'java.util.concurrent.ConcurrentHashMap': ChainedMapHandler(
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
    '''Synthetic children of a Scala object, chosen by its runtime class.'''

    def __init__(self, valobj, internal_dict):
        self.valobj = valobj
        self.slots = None

    def update(self):
        self.slots = None
        return False

    def _resolve(self):
        if self.slots is None:
            self.slots = []
            self.by_name = {}
            try:
                rt = runtime_for(self.valobj.GetTarget())
                obj = rt.object(object_address(self.valobj)) if rt else None
                if obj is not None:
                    self.slots = [s for s in obj.info.handler.children(obj) if s.type is not None]
                    for index, slot in enumerate(self.slots):
                        self.by_name.setdefault(slot.name, index)
            except Exception as e:
                log.exception('%s', e)
        return self.slots

    def has_children(self):
        try:
            rt = runtime_for(self.valobj.GetTarget())
            obj = rt.object(object_address(self.valobj)) if rt else None
            return obj is not None and obj.info.handler.has_children(obj)
        except Exception as e:
            log.exception('%s', e)
            return False

    def num_children(self, max_children=None):
        return len(self._resolve())

    def get_child_index(self, name):
        self._resolve()
        return self.by_name.get(name, -1)

    def get_child_at_index(self, index):
        slots = self._resolve()
        if not 0 <= index < len(slots):
            return None
        slot = slots[index]
        child = self.valobj.CreateValueFromAddress(slot.name, slot.addr, slot.type)
        if slot.format is not None:
            child.SetFormat(slot.format)
        return child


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
