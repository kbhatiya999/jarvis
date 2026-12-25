from studio.feature import Feature


def _build(ctx) -> None:
    from features.distill.ui import build
    build(ctx)


FEATURE = Feature(id="distill", title="Distill", order=65, build=_build, group="Voice Lab",
                  hint="Convert speech clips with a voice model, then train a small on-device voice.", beta="hide")
