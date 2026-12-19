from features.sources.api import register
from features.sources.ui import build
from studio.feature import Feature

FEATURE = Feature(id="sources", title="Sources", order=10, build=build, group="Assets", hint="Import local media files onto the workbench.", api=register)
