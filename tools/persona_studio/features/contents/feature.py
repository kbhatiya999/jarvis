from studio.feature import Feature


def _build(ctx) -> None:
    from features.contents.ui import build
    build(ctx)


FEATURE = Feature(id="contents", title="Pack contents", order=35, build=_build, group="Pack",
                  hint="The persona's folder as a tree: every file, what it is for, and a preview.", beta="hide")
