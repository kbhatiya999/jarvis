from features.distill.ui import build
from studio.feature import Feature

FEATURE = Feature(id="distill", title="Distill", order=65, build=build, group="Voice Lab",
                  hint="Convert speech clips with a voice model, then train a small on-device voice.")
