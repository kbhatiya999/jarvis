from features.audio.ui import build
from studio.feature import Feature

FEATURE = Feature(
    id="audio",
    title="Audition",
    order=1,
    build=build,
    group="Audio",
    hint="Hear the plain voice, your voice model, and the small voice side by side.",
)
