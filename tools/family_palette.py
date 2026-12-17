"""Palette of the sealed-cube and alcove machine family.

Every sprite of tools/generate_family_assets.py takes its colours from here.
The casing is a dark neutral grey, so status colours and the light steel of
trims and showpieces stand out against it, while recesses stay a step darker
still. Colour is reserved for meaning: status, mode and device identity.
"""
from machine_palette import COPPER_CONTACT, FAMILY, RGB


def rgb(value):
    return tuple(bytes.fromhex(value.lstrip('#')))


def scale(color, factor):
    """Darken a colour toward black."""
    return tuple(max(0, min(255, round(channel * factor))) for channel in color)


def lighten(color, amount):
    """Mix a colour toward white."""
    return tuple(round(channel + (255 - channel) * amount) for channel in color)


# Casing roles, light to dark. The edge stays readable against the darker graphite field.
HIGHLIGHT = rgb('#495059')
BASE = rgb('#2b2f35')
SHADE = rgb('#1d2127')
SEAM = rgb('#13161b')
WELL = rgb('#0a0d11')
# Light steel of keys, knobs, process hardware and mounted cell faceplates.
TRIM = rgb('#c3ccce')
STEEL = rgb('#9aa6ab')
STEEL_SHADE = rgb('#6b777d')
STEEL_DEEP = rgb('#4a545a')
# Connector hardware is dark gunmetal; broad frames should belong to the graphite casing.
PORT_METAL = rgb('#46515b')
PORT_LIGHT = rgb('#64727e')
PORT_DARK = rgb('#2d363f')
PORT_AUTOMATIC = rgb('#64727e')
COPPER = COPPER_CONTACT
COPPER_LIGHT = lighten(COPPER, .22)
COPPER_DARK = scale(COPPER, .72)
# The maker's badge sits in the floor shade of a front, so it is drawn a step brighter than a contact.
BADGE = COPPER
BADGE_LIGHT = COPPER_LIGHT
IVORY = rgb('#e4decc')
# The cable jacket stays below the casing, so a cable reads as a line in front of a machine.
JACKET = rgb('#181c22')

# A hue on a cell or lamp always means status, never tier or decoration.
LED = {
    'blue': rgb('#54b8f1'),
    'green': rgb('#4fe18e'),
    'amber': rgb('#f1c54a'),
    'red': rgb('#eb5862'),
}
# The dark phase of the blinking red light stays red, so an unreadable cell never reads as an empty bay.
LED_RED_DIM = rgb('#a33a42')

# Live Quantum network identifiers. Blue and Red reuse RGB['blue'] and RGB['ember'].
NETWORK_VIOLET = rgb('#aa45ff')
NETWORK_LILAC = rgb('#eaa6f9')
NETWORK_ORANGE = rgb('#ff9015')
NETWORK_AMBER = rgb('#ffdc2c')
NETWORK_GREEN = rgb('#49c669')
NETWORK_TURQUOISE = rgb('#2ff4dc')

# Primal Matter has a signature apart from the Matrix Crystal recipe hues.
PRIMAL_CORE = rgb('#ffffff')
PRIMAL_CORE_SOFT = rgb('#efe6ff')
PRIMAL_LIGHT = rgb('#ae8eff')
PRIMAL_BODY = rgb('#8a5cff')
PRIMAL_DEEP = rgb('#4c24b2')
PRIMAL_VOID = rgb('#1c0e4a')
PRIMAL_INK = rgb('#1e1546')
PRIMAL_TEAL = rgb('#46e0c8')
PRIMAL_COOL = rgb('#5cc8ff')
PRIMAL_WARM = rgb('#ff6ad5')
PRIMAL_GOLD = rgb('#ffb37a')

ACTIVITY_ON = RGB['mint']
ACTIVITY_OFF = rgb('#275c63')
# A screen or lens that waits for its network keeps a dim tint of its device colour.
STANDBY = .45

# Cable tiers differ by stripe colour and by stripe width in texels.
# Unified Mekanism-aligned tier palette (framed in dark graphite):
# Basic Mint-Green (#3ef090), Reinforced Coral-Red (#e8644d), Resonant Cyan-Blue (#2adbe1);
# Primal uses the animated 5-stop PRIMAL_RING_CYCLE.
CABLE_TIERS = {
    'matter_cable': {'stripe': rgb('#3ef090'), 'width': 2, 'dashed': False},
    'reinforced_matter_cable': {'stripe': rgb('#e8644d'), 'width': 4, 'dashed': False},
    'resonant_matter_cable': {'stripe': rgb('#2adbe1'), 'width': 4, 'dashed': True},
    'primal_matter_cable': {'stripe': PRIMAL_BODY, 'width': 4, 'dashed': True, 'primal': True},
}

# An Energy Cube is built with this cable and inherits only its tier band, never its recipe-crystal identity.
ENERGY_CABLE_TIERS = {
    'energy_cube': 'matter_cable',
    'reinforced_energy_cube': 'reinforced_matter_cable',
    'resonant_energy_cube': 'resonant_matter_cable',
    'primal_energy_cube': 'primal_matter_cable',
}

# Matter Cells wear ReMatter's unified tier stripe colours across sizes (4M Basic Green, 16M Reinforced Coral-Red,
# 64M Resonant Cyan-Blue); 256M wears its Mint Matrix Crystal (#57cddb) set in Netherite-dark armour.
MATTER_CELL_TIERS = {
    'matter_cell_4m': 'matter_cable',
    'matter_cell_16m': 'reinforced_matter_cable',
    'matter_cell_64m': 'resonant_matter_cable',
}


# Machine Port modes in the order of the block state property.
# All Inputs use cool hues (Blue / Cyan / Emerald Green); all Outputs use warm red/orange hues (Copper / Coral / Ember Red).
PORT_MODES = {
    'automatic': PORT_AUTOMATIC,
    'item_input': RGB['blue'],
    'item_output': RGB['copper'],
    'fluid_input': LED['blue'],
    'fluid_output': LED['red'],
    'power': LED['green'],
    'power_output': RGB['ember'],
    'matter': RGB['mint'],
    'chemical': RGB['ice'],
    'redstone': LED_RED_DIM,
    'disabled': SEAM,
}
# Direction is a functional marking shared across Energy Cubes and Machine Power Ports.
PORT_ENERGY_INPUT = LED['green']
PORT_ENERGY_OUTPUT = RGB['ember']
ENERGY_PORT_MODES = ('energy_input', 'energy_output', 'energy_input_output')
PORT_UNFORMED = SHADE


def accent(device):
    """The device accent keeps its existing assignment."""
    return RGB[FAMILY[device]]
