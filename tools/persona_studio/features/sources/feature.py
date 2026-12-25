from studio.feature import Feature


def _build(ctx) -> None:
    from features.sources.ui import build
    build(ctx)


def _api() -> None:
    from features.sources.api import register
    register()


FEATURE = Feature(id="sources", title="Sources", order=10, build=_build, group="Assets",
                  hint="Import local media files onto the workbench.", api=_api, beta="hide")
