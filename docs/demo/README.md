# Interactive demo

The demo opens on Tonight at 18:46 on Saturday. It runs locally in the browser with a simulated BedJet and sample alarms.
Use **Settings → Simulator** to advance a running programme, try a lost connection, preview the morning recap or open the widgets.

| Try it | What to check |
| --- | --- |
| [An alarm in five minutes](https://willzy12h.github.io/bedjet-android/demo/?nap=5&view=card#tonight) | Start a short nap. The overnight wake stays at 10:00. |
| [Live fan controls](https://willzy12h.github.io/bedjet-android/demo/?case=heat&detail=open#tonight) | Turn down the active step, then edit a future step. The numbered marker follows the simulated device report. |
| [Saved presets](https://willzy12h.github.io/bedjet-android/demo/?presets=example#remote) | Edit the Turbo then cool example, save it and run it from Remote. |

GitHub Pages serves the files directly from `main`, folder `/docs`. The public entry point is
<https://willzy12h.github.io/bedjet-android/demo/>. Run `python3 -m http.server --directory docs` from the project root
and open <http://localhost:8000/demo/> to try changes locally.

## Updating it

- The demo is hand-written. Check changes against the corresponding Android screens and update the build, main commit and UTC date in `index.html`. Help and about displays these values. For an unreleased candidate, the commit identifies its main baseline.
- Pages, overlays, simulated commands and scenarios live in `demo.js`. `nap-plan.js` resolves nap times. `stage-bars.js` draws numbered programme bars. `bedside.css` styles the bedside controls alongside the Midnight Ink styles.
- Keep assets local and use relative URLs so the same files work at the repository's Pages path and on a local server.
- The Figtree and Bricolage Grotesque fonts in `fonts/` use the [SIL Open Font Licence](../licences/). See the project's [licence](../../LICENSE) and [third-party notices](../../NOTICE).
