from studio.feature import Feature


def _build(ctx) -> None:
    from features.activity.ui import build
    build(ctx)


FEATURE = Feature(id="activity", title="Activity", order=70, build=_build, group="System",
                  hint="Every file the studio created, changed or deleted.", beta="hide")
