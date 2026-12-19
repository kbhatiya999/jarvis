"""Plan 98/1.3: the layering guard. Scans imports with ast (nothing is imported or executed)."""
from __future__ import annotations

import ast
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
FEATURES = ROOT / "features"
FEATURE_DIRS = sorted(p for p in FEATURES.iterdir() if p.is_dir() and (p / "__init__.py").exists())


def imports(path: Path) -> list[tuple[int, str, tuple[str, ...]]]:
    """(line, dotted module, imported names) for every import in the file; relative imports get a leading dot per level."""
    out = []
    for node in ast.walk(ast.parse(path.read_text(encoding="utf-8"), filename=str(path))):
        if isinstance(node, ast.Import):
            out += [(node.lineno, a.name, ()) for a in node.names]
        elif isinstance(node, ast.ImportFrom):
            out.append((node.lineno, "." * node.level + (node.module or ""), tuple(a.name for a in node.names)))
    return out


def rel(path: Path) -> str:
    return str(path.relative_to(ROOT))


def violations(paths: list[Path], forbidden_roots: set[str]) -> list[str]:
    bad = []
    for path in paths:
        for line, module, _ in imports(path):
            if module.split(".")[0] in forbidden_roots:
                bad.append(f"{rel(path)}:{line} imports {module}")
    return bad


def test_core_never_imports_gradio_studio_features_app_or_api():
    bad = violations(sorted((ROOT / "core").glob("*.py")), {"gradio", "studio", "features", "app", "api"})
    assert not bad, "core/ must stay pure:\n" + "\n".join(bad)


def test_studio_never_imports_features_app_or_api():
    bad = violations(sorted((ROOT / "studio").glob("*.py")), {"features", "app", "api"})
    assert not bad, "studio/ is the shared kit and must not depend on its users:\n" + "\n".join(bad)


def test_a_feature_imports_only_core_studio_and_itself():
    bad = []
    for fdir in FEATURE_DIRS:
        for path in sorted(fdir.rglob("*.py")):  # panels/ and any other subfolder are scanned too
            for line, module, names in imports(path):
                parts = module.split(".")
                what = f"{rel(path)}:{line} imports {module}"
                if module.startswith(".."):
                    bad.append(what + " (a relative import above the feature)")
                elif parts[0] in ("app", "api"):
                    bad.append(what)
                elif parts[0] == "features":
                    if len(parts) == 1 and any(n != fdir.name for n in names):
                        bad.append(what + " " + ", ".join(names) + " (another feature)")
                    elif len(parts) > 1 and parts[1] != fdir.name:
                        bad.append(what + " (another feature)")
    assert not bad, "a feature may import only core, studio and its own package:\n" + "\n".join(bad)


def test_app_py_is_only_the_entry_point():
    allowed = {"os", "studio.shell"}
    bad = [f"app.py:{line} imports {module}" for line, module, _ in imports(ROOT / "app.py") if module not in allowed]
    assert not bad, "app.py may import only os and studio.shell:\n" + "\n".join(bad)


def feature_call(fdir: Path) -> ast.Call:
    """The `FEATURE = Feature(...)` call at the top level of features/<id>/feature.py."""
    path = fdir / "feature.py"
    assert path.is_file(), f"{rel(fdir)} has no feature.py"
    for node in ast.parse(path.read_text(encoding="utf-8")).body:
        if isinstance(node, ast.Assign) and any(isinstance(t, ast.Name) and t.id == "FEATURE" for t in node.targets):
            assert isinstance(node.value, ast.Call), f"{rel(path)}: FEATURE must be a Feature(...) call"
            return node.value
    pytest.fail(f"{rel(path)} has no top-level FEATURE")


def literal(call: ast.Call, name: str, fdir: Path):
    for kw in call.keywords:
        if kw.arg == name:
            assert isinstance(kw.value, ast.Constant), f"{rel(fdir / 'feature.py')}: {name} must be a literal"
            return kw.value.value
    pytest.fail(f"{rel(fdir / 'feature.py')}: FEATURE has no {name}=")


def test_every_feature_folder_exports_a_feature_named_like_the_folder():
    assert FEATURE_DIRS, "no features found"
    for fdir in FEATURE_DIRS:
        call = feature_call(fdir)
        assert literal(call, "id", fdir) == fdir.name, f"{rel(fdir / 'feature.py')}: id must equal the folder name {fdir.name!r}"


def test_feature_ids_and_orders_are_unique():
    ids, orders = {}, {}
    for fdir in FEATURE_DIRS:
        call = feature_call(fdir)
        for seen, key in ((ids, "id"), (orders, "order")):
            value = literal(call, key, fdir)
            assert value not in seen, f"{rel(fdir / 'feature.py')}: {key} {value!r} is also used by {seen[value]}"
            seen[value] = rel(fdir / "feature.py")
