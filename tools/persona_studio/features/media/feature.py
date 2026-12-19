from features.media.api import register
from features.media.ui import build
from studio.feature import Feature

FEATURE = Feature(id="media", title="Media", order=20, build=build, group="Assets", hint="Inspect and crop the workbench pictures for the phone.", api=register)
