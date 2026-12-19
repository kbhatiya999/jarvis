"""Jarvis Persona Studio entry point (plan 77/1.4, split into layers in plan 98).

Run: mise run tilt:studio (scripts/studio.sh serve sets GRADIO_SERVER_NAME/PORT); started any other way it refuses.
The UI is built by studio/shell.py from the folders in features/.
"""
import os

from studio.shell import CSS, build_app

if __name__ == "__main__":
    if not os.environ.get("STUDIO_VIA_TILT"):
        raise SystemExit("Start the Studio with: mise run tilt:studio")
    os.environ["PERSONA_STUDIO_OWNER"] = str(os.getpid())  # everything it starts inherits this (core/processes.py)
    build_app().launch(
        server_name=os.environ.get("GRADIO_SERVER_NAME", "127.0.0.1"),
        server_port=int(os.environ.get("GRADIO_SERVER_PORT", "7860")),
        css=CSS,
    )
