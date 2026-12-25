from studio.feature import Feature


def _build(ctx) -> None:
    from features.media.ui import build
    build(ctx)


def _api() -> None:
    from features.media.api import register
    register()


FEATURE = Feature(id="media", title="Media", order=20, build=_build, group="Assets",
                  hint="Inspect and crop the workbench pictures for the phone.", api=_api, beta="hide")
