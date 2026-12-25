from studio.feature import Feature


def _build(ctx) -> None:
    from features.voice.ui import build
    build(ctx)


FEATURE = Feature(id="voice", title="Voice", order=60, build=_build, group="Voice Lab",
                  hint="Make a voice that sounds like you: references, engine, trials, recording.", beta="hide")
