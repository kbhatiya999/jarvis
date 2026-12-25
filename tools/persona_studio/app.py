"""Jarvis Persona Studio entry point (plan 77/1.4, split into layers in plan 98).

Run: mise run tilt:studio (scripts/studio.sh serve sets GRADIO_SERVER_NAME/PORT); started any other way it refuses.
Beta profile (plan 146/1.2): mise run tilt:studio-beta (STUDIO_PROFILE=beta, STUDIO_BETA_PASSWORD >= 8 chars).
The UI is built by studio/shell.py from the folders in features/.
"""
import os

from studio.profile import is_beta
from studio.shell import CSS, build_app

if __name__ == "__main__":
    if not os.environ.get("STUDIO_VIA_TILT"):
        raise SystemExit("Start the Studio with: mise run tilt:studio")
    launch_kwargs: dict = {
        "server_name": os.environ.get("GRADIO_SERVER_NAME", "127.0.0.1"),
        "server_port": int(os.environ.get("GRADIO_SERVER_PORT", "7860")),
        "css": CSS,
    }
    if is_beta():
        password = os.environ.get("STUDIO_BETA_PASSWORD", "")
        if len(password) < 8:
            raise SystemExit(
                "Beta profile requires STUDIO_BETA_PASSWORD with at least 8 characters "
                "(put it in .tilt-inputs/beta-password and run: mise run tilt:studio-beta)."
            )
        launch_kwargs.update(auth=("beta", password), footer_links=[], show_error=False)  # Gradio 6 has no show_api in launch(); no footer means no API docs link
    if os.environ.get("STUDIO_SHARE") == "1":
        # 146/1.11 a public https://*.gradio.live link, beta profile only (password above); the owner profile is never shared
        if not is_beta():
            raise SystemExit("A public link is only for the beta profile: mise run tilt:studio-beta-public")
        launch_kwargs["share"] = True
    os.environ["PERSONA_STUDIO_OWNER"] = str(os.getpid())  # everything it starts inherits this (core/processes.py)
    build_app().launch(**launch_kwargs)
