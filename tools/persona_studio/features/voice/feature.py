from features.voice.ui import build
from studio.feature import Feature

FEATURE = Feature(id="voice", title="Voice", order=60, build=build, group="Voice Lab", hint="Make a voice that sounds like you: references, engine, trials, recording.")
