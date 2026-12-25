from studio.feature import Feature


def _build_audition(ctx) -> None:
    from features.audio.ui import build
    build(ctx)


def _build_reference(ctx) -> None:
    from features.audio.reference_ui import build
    build(ctx)


def _build_rounds(ctx) -> None:
    from features.audio.rounds_ui import build
    build(ctx)


def _build_review(ctx) -> None:
    from features.audio.review_ui import build
    build(ctx)


def _build_models(ctx) -> None:
    from features.audio.models_ui import build
    build(ctx)


def _build_small_voice(ctx) -> None:
    from features.audio.small_voice_ui import build
    build(ctx)


FEATURE = Feature(
    id="audio",
    title="Audition",
    order=1,
    build=_build_audition,
    group="Audio",
    hint="Hear the plain voice, your voice model, and the small voice side by side.",
    beta="hide",
)

EXTRA_FEATURES = (
    Feature(
        id="audio_reference",
        title="Reference",
        order=0,
        build=_build_reference,
        group="Audio",
        hint="One reference file per step and measured numbers to guide each choice.",
        beta="hide",
    ),
    Feature(
        id="audio_rounds",
        title="Rounds",
        order=2,
        build=_build_rounds,
        group="Audio",
        hint="Name a round, run it, hear A vs B, and measure the change against the reference.",
        beta="hide",
    ),
    Feature(
        id="audio_review",
        title="Review",
        order=3,
        build=_build_review,
        group="Audio",
        hint="Listen to a round's sample clips one by one, rate them. Training starts only after the owner approves the clips.",
        beta="show",
    ),
    Feature(
        id="audio_models",
        title="Models",
        order=4,
        build=_build_models,
        group="Audio",
        hint="Audio model types by purpose, where to find them, and local drop folders.",
        beta="hide",
    ),
    Feature(
        id="audio_small_voice",
        title="Small voice",
        order=5,
        build=_build_small_voice,
        group="Audio",
        hint="Make clips, train the small voice, and hear each trial in one place.",
        beta="hide",
    ),
)
