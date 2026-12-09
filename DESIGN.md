# AI Anywhere · Midnight violet and Lavender mist

AI Anywhere opens in **Midnight violet** (夜蓝 · 柔紫) on a fresh installation. Its light counterpart is **Lavender mist** (雾白 · 柔紫). Both themes reserve violet for primary controls and use teal sparingly for secondary emphasis. Their flat surfaces and compact controls draw on [Stringers Graphite Query](https://stringers.io/styles/cards/graphite-query.md).

The web app and Android share the definitions in `web/src/graphite-palettes.ts`. The stored IDs remain `graphite-night` and `graphite-day` so existing selections survive an upgrade. A user's saved theme takes precedence.

| Role | 夜蓝 · 柔紫 | 雾白 · 柔紫 |
| --- | --- | --- |
| Canvas | `#0B1026` | `#F4F4FB` |
| Sidebar | `#10162C` | `#EBEDF8` |
| Panel | `#171F39` | `#FEFEFF` |
| Border | `#303B58` | `#CED2E4` |
| Body text | `#EEF0FF` | `#222843` |
| Secondary text | `#A6B0CA` | `#56617B` |
| Primary control | `#B6A3FF` | `#694DB7` |
| Secondary accent | `#70D8DB` | `#15757D` |

## Interaction

- Keep pending approvals and running tasks independently reachable on Android. Identify the originating computer or local phone agent beside its work.
- Give each Run one prominent action based on its state and the current user's permission. Open step details on selection.
- Keep a question and its replies together. Count invited agents once, and keep delegated calls in the thread. Use the agent's identity color on its name and avatar, a quieter tint on its background, and neutral ink for long answers.
- Show recipients beside the message draft. Keep the reason a search is unavailable beside the control where the user can change recipients.
