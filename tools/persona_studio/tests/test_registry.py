"""Plan 98/1.1: feature discovery and the shell."""
from __future__ import annotations

import importlib
import sys
import textwrap

import pytest

import features
from studio import registry
from studio.shell import build_app

EXPECTED = [("audio_reference", "Reference"), ("audio", "Audition"), ("audio_rounds", "Rounds"), ("audio_review", "Review"), ("audio_models", "Models"), ("audio_small_voice", "Small voice"),
            ("sources", "Sources"), ("media", "Media"), ("fit_loop", "Fit and Loop"),
            ("contents", "Pack contents"), ("manifest", "Manifest"), ("export", "Export"), ("voice", "Voice"), ("distill", "Distill"), ("processes", "Processes"), ("activity", "Activity")]


def tab_labels(demo) -> list[str]:
    """The navigation buttons, in order (plan 100: grouped navigation replaced the tabs)."""
    nav = {f.title for f in registry.discover()}
    return [c["props"]["value"] for c in demo.config["components"] if c["type"] == "button" and c["props"].get("value") in nav]


def test_discover_returns_the_sixteen_features_in_order():
    found = registry.discover()
    assert [(f.id, f.title) for f in found] == EXPECTED
    assert [f.order for f in found] == [0, 1, 2, 3, 4, 5, 10, 20, 30, 35, 40, 50, 60, 65, 68, 70]


def test_build_app_has_one_nav_button_per_feature_in_group_order():
    assert tab_labels(build_app()) == [title for _, title in EXPECTED]


def test_beta_profile_builds_only_the_review_page():
    """146/1.2: in beta every feature but Review is dropped before it is built, so its routes never exist."""
    assert [f.id for f in registry.discover("beta")] == ["audio_review"]


def write_feature(root, name: str, order: int, ident: str | None = None) -> None:
    pkg = root / name
    pkg.mkdir(parents=True)
    (pkg / "__init__.py").write_text("")
    (pkg / "feature.py").write_text(textwrap.dedent(f"""
        import gradio as gr
        from studio.feature import Feature

        def build(ctx):
            gr.Markdown("extra feature")

        FEATURE = Feature(id={(ident or name)!r}, title="Extra {name}", order={order}, build=build)
    """))


@pytest.fixture
def extra_path(tmp_path):
    ext = tmp_path / "ext"
    ext.mkdir()
    features.__path__.append(str(ext))
    importlib.invalidate_caches()
    yield ext
    features.__path__.remove(str(ext))
    for name in [m for m in sys.modules if m.startswith("features.") and m.split(".")[1].startswith("zz_")]:
        del sys.modules[name]
    importlib.invalidate_caches()


def test_a_new_feature_folder_shows_up_without_editing_shared_files(extra_path):
    write_feature(extra_path, "zz_extra", 15)
    assert [f.id for f in registry.discover()] == ["audio_reference", "audio", "audio_rounds", "audio_review", "audio_models", "audio_small_voice", "sources", "zz_extra", "media", "fit_loop", "contents", "manifest", "export", "voice", "distill", "processes", "activity"]
    assert tab_labels(build_app()) == ["Reference", "Audition", "Rounds", "Review", "Models", "Small voice", "Sources", "Media", "Fit and Loop", "Pack contents", "Manifest", "Export", "Voice", "Distill", "Processes", "Activity", "Extra zz_extra"]  # an ungrouped feature goes under "Other", last


def test_duplicate_ids_are_refused(extra_path):
    write_feature(extra_path, "zz_dupe", 99, ident="media")
    with pytest.raises(registry.RegistryError, match="Duplicate feature ids"):
        registry.discover()


def test_a_folder_without_feature_py_or_FEATURE_is_refused(extra_path):
    (extra_path / "zz_empty").mkdir()
    (extra_path / "zz_empty" / "__init__.py").write_text("")
    with pytest.raises(registry.RegistryError, match="no feature.py"):
        registry.discover()
    (extra_path / "zz_empty" / "feature.py").write_text("X = 1\n")
    with pytest.raises(registry.RegistryError, match="does not export FEATURE"):
        registry.discover()
