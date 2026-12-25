from studio.feature import Feature


def _build(ctx) -> None:
    from features.fit_loop.ui import build
    build(ctx)


FEATURE = Feature(id="fit_loop", title="Fit and Loop", order=30, build=_build, group="Assets",
                  hint="Fit a picture to the folded phone and make it breathe.", beta="hide")
