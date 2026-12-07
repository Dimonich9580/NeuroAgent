# Screen Inventory — NeuroAgent v1

Entry: `MainActivity` (`ComponentActivity`), Material3 `Scaffold` with a bottom
`NavigationBar`. Navigation host starts at `Tab.CHAT.route`.

| Screen | Route | Composable | Tab label | Notes |
|--------|-------|------------|-----------|-------|
| Chat | `chat` | `ChatScreen()` | Чат | default start destination |
| Terminal | `terminal` | `TerminalScreen()` | Терминал | ANSI rendering; manual fallback for the Termux `RUN_COMMAND` path |
| Settings | `settings` | `SettingsScreen()` | Настройки | appearance, language, permissions |

Tab switching: `popUpTo(startDestinationId) { saveState = true }`,
`launchSingleTop = true`, `restoreState = true`.

## Source files

- `com/neuroagent/MainActivity.kt` — app root, nav host
- `com/neuroagent/ui/ChatScreen.kt`
- `com/neuroagent/ui/ChatViewModel.kt`
- `com/neuroagent/ui/SettingsScreen.kt`
- `com/neuroagent/ui/TerminalScreen.kt`
- `com/neuroagent/ui/Markdown.kt`