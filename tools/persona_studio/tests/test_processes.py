"""Plan 102/1.7: which processes are the Studio's, and that stopping really ends them, orphans included."""
import os
import subprocess
import sys
import time

from core import processes

APP = f"{processes.HERE}/.venv/bin/python app.py"


def row(pid, ppid, command="x"):
    return (pid, ppid, 0.0, 10.0, "00:01", command)


def test_states_of_studio_child_other_and_orphan():
    rows = [row(10, 1, APP), row(11, 10), row(12, 11), row(20, 1, APP), row(30, 1, "worker"), row(40, 1, "unrelated")]
    found = {p.pid: p.state for p in processes.scan(10, rows, {11: 10, 30: 999})}
    assert found == {10: "studio", 11: "child", 12: "child", 20: "other studio", 30: "orphan"}


def test_an_orphan_in_its_own_session_is_found_and_stopped(tmp_path):
    pidfile = tmp_path / "pid"
    child = "import time; time.sleep(60)"
    starter = (f"import subprocess,sys; p=subprocess.Popen([sys.executable,'-c',{child!r}], start_new_session=True,"
               f" stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL); open({str(pidfile)!r},'w').write(str(p.pid))")
    subprocess.run([sys.executable, "-c", starter], env={**os.environ, processes.MARK: "99999999"}, check=True)
    pid = int(pidfile.read_text())
    try:
        time.sleep(0.3)
        assert {p.pid: p.state for p in processes.scan(os.getpid())}.get(pid) == "orphan"
        assert processes.stop([pid], os.getpid()) == [pid]
        assert pid not in {p.pid for p in processes.scan(os.getpid())}
    finally:
        try:
            os.kill(pid, 9)
        except ProcessLookupError:
            pass


def test_stop_ignores_processes_that_are_not_the_studios():
    assert processes.stop([1, os.getpid()], os.getpid()) == []
