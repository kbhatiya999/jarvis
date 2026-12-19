from features.activity.ui import build
from studio.feature import Feature

FEATURE = Feature(id="activity", title="Activity", order=70, build=build, group="System", hint="Every file the studio created, changed or deleted.")
