from studio.feature import Feature


def _build(ctx) -> None:
    from features.processes.ui import build
    build(ctx)


FEATURE = Feature(id="processes", title="Processes", order=68, build=_build, group="System",
                  hint="What the Studio is running right now, including leftovers, and a way to stop them.", beta="hide")
