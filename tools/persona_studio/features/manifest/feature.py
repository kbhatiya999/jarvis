from studio.feature import Feature


def _build(ctx) -> None:
    from features.manifest.ui import build
    build(ctx)


FEATURE = Feature(id="manifest", title="Manifest", order=40, build=_build, group="Pack",
                  hint="Describe the persona pack: stills, clips, sounds.", beta="hide")
