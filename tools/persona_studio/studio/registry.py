"""Finds the features: every package features/<name> with a feature module that exports FEATURE."""
from __future__ import annotations

import importlib
import pkgutil

from studio.feature import Feature
from studio.profile import profile


class RegistryError(RuntimeError):
    pass


def discover(active_profile: str | None = None) -> list[Feature]:
    """Discover features in features/. In the beta profile (plan 146/1.2), drop every feature unless beta == "show"."""
    package = importlib.import_module("features")  # by name: the kit never imports a feature at module level
    found: list[Feature] = []
    for info in pkgutil.iter_modules(package.__path__):
        if not info.ispkg:
            continue
        module_name = f"features.{info.name}.feature"
        try:
            module = importlib.import_module(module_name)
        except ModuleNotFoundError as exc:
            if exc.name == module_name:
                raise RegistryError(f"features/{info.name} has no feature.py") from exc
            raise
        feature = getattr(module, "FEATURE", None)
        if not isinstance(feature, Feature):
            raise RegistryError(f"{module_name} does not export FEATURE (a studio.feature.Feature)")
        found.append(feature)
        for extra in getattr(module, "EXTRA_FEATURES", ()):
            if not isinstance(extra, Feature):
                raise RegistryError(f"{module_name} EXTRA_FEATURES contains a non-Feature: {extra!r}")
            found.append(extra)
    ids = [f.id for f in found]
    dupes = sorted({i for i in ids if ids.count(i) > 1})
    if dupes:
        raise RegistryError(f"Duplicate feature ids: {dupes}")
    active = active_profile if active_profile is not None else profile()
    if active == "beta":
        found = [f for f in found if f.beta == "show"]
    return sorted(found, key=lambda f: (f.order, f.id))
