from features.contents.ui import build
from studio.feature import Feature

FEATURE = Feature(id="contents", title="Pack contents", order=35, build=build, group="Pack",
                  hint="The persona's folder as a tree: every file, what it is for, and a preview.")
