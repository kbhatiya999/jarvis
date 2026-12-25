from studio.feature import Feature


def _build(ctx) -> None:
    from features.export.ui import build
    build(ctx)


def _api() -> None:
    from features.export.api import register
    register()


FEATURE = Feature(id="export", title="Export", order=50, build=_build, group="Pack",
                  hint="Validate the pack and write the zip.", api=_api, beta="hide")
