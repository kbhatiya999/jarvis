from features.manifest.ui import build
from studio.feature import Feature

FEATURE = Feature(id="manifest", title="Manifest", order=40, build=build, group="Pack", hint="Describe the persona pack: stills, clips, sounds.")
