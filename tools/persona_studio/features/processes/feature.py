from features.processes.ui import build
from studio.feature import Feature

FEATURE = Feature(id="processes", title="Processes", order=68, build=build, group="System",
                  hint="What the Studio is running right now, including leftovers, and a way to stop them.")
