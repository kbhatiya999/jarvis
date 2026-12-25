from features.audio.models_ui import build as build_models
from features.audio.reference_ui import build as build_reference
from features.audio.review_ui import build as build_review
from features.audio.rounds_ui import build as build_rounds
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
        id="audio_reference",
        title="Reference",
        order=0,
        build=build_reference,
        group="Audio",
        hint="One reference file per step and measured numbers to guide each choice.",
    ),
    Feature(
        id="audio_rounds",
        title="Rounds",
        order=2,
        build=build_rounds,
        group="Audio",
        hint="Name a round, run it, hear A vs B, and measure the change against the reference.",
    ),
    Feature(
        id="audio_review",
        title="Review",
        order=3,
        build=build_review,
        group="Audio",
        hint="Listen to a round's sample clips one by one, rate them, and approve training.",
    ),
    Feature(
        id="audio_models",
        title="Models",
        order=4,
        build=build_models,
        group="Audio",
        hint="Audio model types by purpose, where to find them, and local drop folders.",
    ),
    Feature(
        id="audio_small_voice",
        title="Small voice",
        order=5,
        build=build_small_voice,
        group="Audio",
        hint="Make clips, train the small voice, and hear each trial in one place.",
    ),
)
