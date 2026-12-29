"""Shapes of SIMD vectors, imported by templates of nativelib.

The same shapes are listed in `SimdOps.Types` of the compiler plugin and in
`simd.Simd.Repr` and `simd.Mask.Repr` of Scala 3.
"""

WIDTHS = [64, 128, 256, 512]

# Kind of a lane, type of its bits, number of bits
_LANES = [('Int', 'Byte', 8), ('Int', 'Short', 16),
          ('Int', 'Int', 32), ('Int', 'Long', 64),
          ('UInt', 'Byte', 8), ('UInt', 'Short', 16),
          ('UInt', 'Int', 32), ('UInt', 'Long', 64),
          ('Float', 'Float', 32), ('Float', 'Double', 64)]


def lane_type(kind, bits_type):
    return 'U' + bits_type if kind == 'UInt' else bits_type


# Name, kind of a lane, type of its bits, number of its bits, number of lanes
vectors = [('%s%dx%d' % (kind, bits, width // bits), kind, B, bits, width // bits)
           for width in WIDTHS for (kind, B, bits) in _LANES
           if width // bits > 1]
names = [vector[0] for vector in vectors]

# Name, type of bits of a lane, number of its bits, number of lanes
masks = [('Mask%dx%d' % (bits, n), B, bits, n)
         for (_, kind, B, bits, n) in vectors if kind == 'Int']
mask_names = [mask[0] for mask in masks]

# Supported numbers of lanes
counts = sorted(set(vector[4] for vector in vectors))


def bit_mask(n):
    """Type of a number with a bit for each of lanes."""
    return 'Long' if n > 32 else 'Int'


def named(kind, bits, n):
    """Name of the vector of a given shape, None if there is no such vector."""
    name = '%s%dx%d' % (kind, bits, n)
    return name if name in names else None


def conversions(kind, bits, n):
    """Vectors with as many lanes, to which values of lanes can be converted."""
    kinds = ['Int', 'UInt'] if kind == 'Float' else ['Float']
    return [name for name in [named(k, bits, n) for k in kinds] +
            [named(kind, b, n) for b in [bits // 2, bits * 2]] if name]
