from features.audio.models_ui import build as build_models
from features.audio.small_voice_ui import build as build_small_voice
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

EXTRA_FEATURES = (
    Feature(
        id="audio_models",
        title="Models",
        order=2,
        build=build_models,
        group="Audio",
        hint="Audio model types by purpose, where to find them, and local drop folders.",
    ),
    Feature(
        id="audio_small_voice",
        title="Small voice",
        order=3,
        build=build_small_voice,
        group="Audio",
        hint="Make clips, train the small voice, and hear each trial in one place.",
    ),
)
