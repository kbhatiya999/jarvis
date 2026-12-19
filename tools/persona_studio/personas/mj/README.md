# mj persona (Martin James tribute coach)

`persona.json` holds the coach text and design tokens. `assets/` is intentionally empty: no copyrighted media is committed. Media must be openly licensed (`CC0`, `PD`, `CC-BY-4.0` or `CC-BY-SA-4.0`) with credit and source URL, and is added as local files in the studio (Sources tab, then Media tab). Private files can be imported as `user-local`, but the packer refuses those for the bundled pack. Target for the bundled pack: about 12 stills, 3 clips, 12 audio bites, optional font, at most 5 MiB zipped.

Build: run the studio (`mise run tilt:studio`), then `mise run tilt:studio-pack`. Check a zip with `mise run tilt:studio-validate <pack.zip> [saf|bundled]`.
