# Building a screen in `mobile/`

The phone and desktop apps share screens, words and rules. Both have Ashfall and Photocopy (`plan/60`) in light and dark, with colours from `design/tokens.css`. A corner is `corner(8.dp)` or one of the shapes in `parts/Press.kt`, never `RoundedCornerShape`, because Photocopy has none.

Paths are under `shared/src/commonMain/kotlin/app/zerohead/mobile/`.

| Folder | Contents |
|---|---|
| `theme/` | Colours, type, and the owner's choice of light or dark |
| `parts/` | Components, one file for each topic |
| `icons/` | The apps' Lucide icons |
| `character/` | The bots' characters and `AgentFace` |
| `trust/` | The rules of the account's list of devices, the same as in `crates/trust`. Never change them here alone |
| `account/` | Signing in, being let in, approving, and signing changes, without a screen. See "The account" |
| `lib/` | Rules without a screen, shared by all the apps |
| `model/`, `data/` | What is read, and how, one file for each group |
| `shell/` | The bars, navigation, and what all screens share (`Here`, `Overview`) |
| `shared/` | Large pieces that several groups use: `ModelRow`, `FolderSheet`, `Files` with `Gallery`, `DictateButton`. Their names and parameters are fixed |
| `screens/<group>/` | Screens and their routes |

## Add a screen

1. Add its route to `screens/<group>/<Group>Routes.kt`:

   ```kotlin
   screen<RunRoute> { RunScreen(here, it.toRoute<RunRoute>().id) }
   ```

   `screen<…>(whole = true)` gives it the whole phone, without the bars. Bars and notices are drawn with each screen (`shell/Page.kt`), so a swipe back moves all of it as one sheet. The places are `Section` in `shell/Here.kt`: Today, Tasks, Team and Library at the bottom, the rest under More.

   On a phone the bar floats over the screen. `Screen` ends its list above it. A screen with a list of its own adds `LocalBarRoom.current` at the bottom. Today lies under the row at the top too (`LocalTopRoom`, `TopCover` in `shell/Around.kt`).
2. Write the screen in its own file in that folder.
3. Add what it reads to `model/<Group>.kt` and `data/<Group>Api.kt`, and each new model to `contract/<Group>Contract.kt`.
4. Add a test to `screens/<Group>Test.kt`.

Nobody else has to change: no shared list of routes, models, methods or answers exists. The groups are `approvals browser chats connectors home inbox library memory more search settings spending start tasks team work`.

A screen looks like this:

```kotlin
@Composable
fun RunScreen(here: Here, id: String) {
    val run = rememberLive(here.computer, here.key("run/$id"), { RunChanges.one(it, id) }) { here.api.runs.get(id) }
    val work = rememberWork()
    Screen(here.onBack) {
        live(run, "Loading the run…") { run ->
            item { Say("Ada worked on this", "4 minutes, $0.12") }
            item { OutlineButton("Stop", enabled = !work.busy) { work.run { here.api.runs.cancel(id) } } }
            item { Trouble(work.error) }
        }
    }
}
```

## In a window

The desktop remembers **Skip sign-up**. Local screens can have no `Owner` and no account. Use `LocalPlaces.current?.manage` to open the sign-in or manage an account. Keep local data, drafts, notices and updates independent of Connect.

The desktop app shows the same screens. A new one needs nothing for it, and these are the places where it can have more:

- `Zh.desk` says how something is drawn: a mouse, a keyboard, a wide window, and things to press from 28 dp. `LocalDesk.current` is what only a computer has, and null on a phone. Never copy a screen for it.
- `Screen(…, wide = Wide.LIST)` gives a list with columns more width than words get.
- `desktop/Dock.kt` has the row at the top and the bar at the foot, `Everybody.kt` the team behind its last button, and `Glance.kt` what stands beside the path. A list leaves `LocalBarRoom` free only on Today, and elsewhere the window does it.
- `desktop/Motion.kt` has every movement of a window: `slidesIn`, `sideIn`, `upIn`. All of them ask `Zh.still`. `Over.way` says from which side the next screen comes.
- While `NothingRoute` is on top, the window itself draws a chat at the right (`AtRest` in `desktop/DesktopCompany.kt`): `Over.talk`, or else the lead's. It is outside of the sections, so it stands still while they change. `staysBeside` puts a chat there, and a task or a page belongs to its section. `openDesk` has it off unless a test asks for it with `lead = true`.
- The bar and the pane float (`desktop/Float.kt`: `floats()`, `AIR`, and the landscape behind the window). Inside them `Turned` swaps `Zh.colors.page` and `raised`, and dialogs and menus swap them back, so a screen uses the same names everywhere.
- Lists use `OpenRow` (`desktop/OpenRow.kt`) with `NeedsHead` and `QuietHead` over each group (`parts/Quiet.kt`) and `TitleLine` for the title and its controls (`parts/Top.kt`). `DeskTasks.kt`, `DeskSpending.kt` and `DeskRoutines.kt` are the window's own, and `TaskRows.kt` is shared with the phone.
- `desktop/Heads.kt`: `ListHead` is a section's title with its search, `PaneHead` the title on the line of the pane's buttons, and `plate()` a notice over every screen. `PathStep`, `PathName`, `PathFace` and `needs()` serve windows too.
- Nothing inside `ListAndDetail` may read `here.sections.now`: a page that is being edited would forget it when its section is left.
- `here.startBeside` opens a chat at the right of the section that is open. The panel of a chat or task stands beside it from 644 px of room, or 860 px with a list there too, and is a page or a dialog below that.
- A section whose list stays beside what it opens is one line in `listOf` (`desktop/DesktopCompany.kt`). `LocalPane` says whether a screen stands beside its list.
- A route that is only a `Sheet` stands over the open screen: both functions of `desktop/Over.kt`.
- Every key is in `Shortcut` (`desktop/Keys.kt`), which is also the list the owner sees with Ctrl+/. Take one with `OnKey(Shortcut.X) { … }`, which gives false to pass it on, or name it on an `IconButton(key = …)`. In a box to write in, `sendOnEnter`, `pasteFiles`, `dropFiles` and `offerKeys` (`desktop/Focus.kt`, `Offers.kt`).
- What is written and not sent is there again after a restart, an update or Quit: `rememberDraft(here, "answer/$id")` for one box and `rememberUnsentForm` for a form (`desktop/Unsent.kt`). What cannot be kept calls `HoldRestart { changed }`: then the update waits and Quit asks once, as it does while a dialog is open. A sign-out forgets all of it, and so does another account. Signing in again as the same person does not (`Desk.wordsBelongTo`).
- In a window `LocalLifecycleOwner` is `desk.seen`: resumed while the window is on the screen, with or without the keyboard, and stopped in the tray. A dialog keeps it through `StillSeen`. Use it for what only goes on while somebody looks.
- What the bar holds lives longer than a section, and each section has its own `Here`. Never `remember(here)` there what has to last.
- A link from outside goes through `placeOf` (`shell/Links.kt`). A new place in `findLink` goes into `PLACES` too. A link only shows something.
- Test with `openDesk { … }` (`jvmTest/…/desktop/DeskHarness.kt`). `key(…)` presses a key and `escape()` is Esc.

## On a phone

Some screens are the phone's own, chosen with `Zh.desk` where the two begin: `PhoneTasks.kt`, `PhoneSpending.kt`, `PhoneTalk.kt`, `PhoneBrowser.kt`. Rules and words stay in `lib/` for both.

- The path: `bend` and `trail` in `parts/Trail.kt`, and for lists `PathStep`, `PathName` and `PathFace` (`screens/approvals/NeedPath.kt`).
- `Modifier.needs()` is the card of something that needs the owner, and nothing else.
- `FoldLine` is a folded group or a way to another page, and `wider` gives a pressed row room around its character (`parts/Quiet.kt`).
- In a chat `TalkHead` lies over `TalkList`, and `HeadRoom` is the room it takes. `Hang` draws work on the dotted line. A window uses the same, and only a task has its own head there. `UnderHead` keeps what gets the focus below the head.
- More is a page on a phone (`MoreRoute`, `screens/more/`) and a menu in a window. `InLibrary` gives each part of the Library its top, and `screens/team/Tree.kt` has the dotted line of the team.
- `largeLetters`: with letters that large, times and faces give their width to the words.

## `Here`

| Use | For |
|---|---|
| `here.go(RunRoute(id))`, `here.replace(…)`, `here.back()` | Moving. Any route opens over any screen |
| `here.onBack` | For `Screen(here.onBack)`. Null on the first screen of a section |
| `here.openChat(task, bot)`, `here.openLead()` | A conversation, always in Team, and the lead's |
| `here.sections.open(Section.TEAM, AgentRoute(id))` | Another section, with something over it |
| `here.api`, `here.computer` | The company, and the whole computer |
| `here.all` | The shared lists. Do not read them again: agents, teams, tasks, the newest 100 runs, Inbox, pending approvals, bots, budgets, costs, projects, memory pages, proposals, connectors, triggers, tools |
| `here.all.nameOf(id)`, `.lines[id]`, `.now` | A name (also of an archived agent), an agent's line, the time |
| `here.levels` | What this computer can do |
| `here.key("run/$id")` | The key of a `rememberLive`. It holds the company, so one never shows the other's data |

## Conversations

`PagePreview.kt` draws one visible page at a time. `PageConversation` keeps failed attempts and heights while a chat is open. Only the source comes from `ui_blocks.read_page`. Use `contract/page.html` for both the picture and **Open**. The desktop helper takes the width, density in pixels, text size, look and page bytes on stdin. Keep the pipe open until the picture arrives. Closing it cancels the work.

A chat and a task (`screens/tasks/TaskTalk.kt`) are drawn from the same parts, in `screens/chats/Talk.kt`: `TalkFrame` with the panel, `TalkList` with its scroll rules, the lines for a day and for new things, `WorkingLine` and `TalkBox`. Change them there and never copy one. What a task's conversation is made of, and why nobody starts on it, is in `lib/TaskTalk.kt`, without a screen.

An agent's task is started only by `CreateTaskSheet` in its chat: the plus, `/task`, Ctrl+N in a window, or `here.openLead(create = true)`. `WhereTasksStartTest` names the few other places that may make a task. Send it again only through its `TaskAttempt`, with the same key.

A message goes through the `Outbox`, in a window for chats and tasks, on a phone for tasks (`rememberTaskOutbox`, kept while the app runs). A chat knows the key of a message, and a task does not: after a lost answer the outbox looks whether the message is in the task, and only the owner's press sends it again. Never send a comment another way.

State that has to come back after the screen was left goes into `rememberSaveable`, as text or a number and never as an enum or an object.

## Data

- **Read** with `rememberLive`. It asks again after a reconnect and after an event its `…Changes` object names, and keeps the last answer while it does. Draw it with `live(…)` in a list or `Loaded(…)` elsewhere: both say loading, error and "out of date". For one thing asked for by its ID say what it is, `live(task, "Loading task…", "task")`, and one that was deleted says that it is gone.
- **Change** through `work.run { … }` of `rememberWork()`. A second press does nothing while the first is on its way, and `work.error` holds the words. A change is never sent twice, so never repeat one by yourself.
- **Methods** are only in `data/`: `read("runs.get")` for what changes nothing, `change("runs.cancel")` for the rest. The test compares both with `methodKinds.ts`.
- **Events:** each `data/` file ends with an object such as `TaskChanges`. Match the events in `crates/core/src/event.rs` and include changes that affect Inbox in `InboxChanges`.
- **Models** hold only the fields used. What can be missing has a default. A kind or a status is a `String`, and one that is unknown is shown and never breaks.
- **Levels:** the app needs level 78. For more, add a question to `Levels` with the constant's name from `contract/apiLevels.ts`. A setting that the computer keeps to itself (`!here.levels.hasRemoteSettings`) can be read, and says `ON_THE_COMPUTER`.

## Components

`PartsTest.kt` draws each of these. Change the two together.

**Page**

```kotlin
Screen(here.onBack, dock = { Dock { WriteBox(text, { text = it }, "Write to Ada", "Write to Ada", "Send") { send() } } }) { item { … } }
Say("Two agents are at work.", "Ada is on the prices.")      // the screen's sentence
Label("At work")                                             // the name of a part
Text("…"); Note("A quiet line."); TextLink("See all") { … }
MarkdownText(body)                                           // what an agent wrote
Exact("Dear Nordic Parts, …")                                // the exact words of something that is sent
```

**Lists**

```kotlin
ListCard { ListRow("Compare the prices", "Ada, 4 min", { here.go(…) }, leading = { AgentFace(id, "Ada", ring = Ring.WORKING) }, trailing = { Chevron() }) }
Dot(Tone.YOU); Badge("In review", icon = Lucide.Clock)
Facts(listOf(Fact("Runs", "3"), Fact("Folder", path, long = true)))
BudgetBar(82, "82% of $50.00 used", warnAt = 80)
Raised { … }; Card { … }
```

**Buttons**

```kotlin
MainButton("Approve") { … }              // at most one on a screen
OutlineButton("Reject") { … }
PlainButton("Look first") { … }
QuietButton("Add details") { … }         // beside a field
Actions { Button("Save") { … }; Button("Cancel", kind = ButtonKind.GHOST) { … } }   // cards in Settings, Memory, Approvals
IconButton(Lucide.Settings, "Settings") { … }
```

**Fields and choices**

```kotlin
Field("Name", hint = "…", error = problem) { Input(name, { name = it }, "Name") }   // rows = 3 for more lines
PasswordInput(state, "Password") { send() }
Select("Tool", listOf(Option("claude", "Claude Code")), tool, { tool = it })        // on a page
PickRow("Agent", options, agent, { agent = it })                                    // in a dialog
Check("Tell me", on, { on = it }); Switch("Use every connector", on, { … }); Choice("Ask me first", "Every time.", picked) { … }
Filters(listOf(Filter("open", "Open", 4)), filter, { filter = it }); Tabs(listOf(Option("raw", "Raw") to null), tab, { tab = it })
```

**Dialogs and menus**

```kotlin
if (open) Sheet("New routine", { open = false }, busy = work.busy, error = work.error,
    out = { PlainButton("Cancel") { open = false } }, main = { MainButton("Create") { work.run { … } } }) { Field(…) { … } }
if (asking) ConfirmSheet("Delete this routine?", "Its tasks stay.", "Delete", { asking = false }, calm = true) { here.api.…; asking = false }
Box { IconButton(Lucide.Ellipsis, "More") { open = true }; if (open) Menu("More", { open = false }) { MenuItem("Rename", { … }, icon = Lucide.Pencil) } }
```

`calm = true` is for what stops, deletes, removes, archives or discards. Inside a dialog `Field`, `Input` and the buttons take the ticket's look by themselves.

**States**

```kotlin
Loading("Reading the tasks…"); Empty("No routines yet", "…") { OutlineButton("New routine") { … } }
Failed(words, onRetry = live::refresh); Trouble(work.error); Alert("Saved.", tone = AlertTone.SUCCESS)
```

**Settings**

```kotlin
SettingLines { SettingLine("Runs at once", "What it does.", "2 runs at once", { Button("Change") { … } }) }   // one line each, in one panel
Switch("Agents hire without asking you", on, { … }, note = "Off: each hire waits.", strong = true)
SettingsCard("Voice", Lucide.Mic, actions = { … }) { … }                                                      // what needs more room
```

Each card is a file of its own in `screens/settings/`, listed in its section in `SettingsScreen.kt`, and in `lib/SettingsIndex.kt` for the search. A test holds that list to `contract/settingsIndex.ts`.

**Colours and type:** `Zh.colors.textMuted`, `Zh.type.small`, `Zh.ink`, `Zh.look.dark`, `Zh.still` (less motion). Never write a colour in a screen. `light` and the sun (`NeedsDisc`) are only for what needs the owner, always with words or a number. `water` is only for what runs.

**Characters:** `AgentFace(id, name, ring)` knows the bot's look and mood. `Character(look, mood = Mood.READ)` is the large one.

**Icons:** use `Lucide.Name` in Kotlin, then run `node mobile/scripts/icons.mjs` after `pnpm --dir site install --frozen-lockfile`. The generator keeps the original palette and finds new names in the apps' sources.

## Tests

```kotlin
class RunsTest {
    private val answers = ANSWERS + ("runs.get" to """{"run":{…}}""") + ("runs.cancel" to "{}")

    @Test
    fun aRun() = everyLook("run", answers) { press("Compare the prices of three suppliers"); see("Stop") }

    @Test
    fun stopIsSentOnce() = openApp(answers) { …; press("Stop"); assertEquals("r1", sent("runs.cancel").word("run_id")) }
}
```

- `openApp` starts the whole app against a table of answers. A method that is not in it gets an error, so add only your group's answers, in your own test.
- `see`, `gone`, `has`, `scrollTo` (what is further down in a list is not there before), `press`, `type`, `enabled`, `sent`, `picture`, `check`. `computer.event("run.updated", data)` is something that happens by itself.
- `everyLook` draws light and dark and checks 360 and 412 dp with letters at 1.0 and 1.6: nothing wider than the phone, nothing to press below 44 dp or without a name, no words cut. The list of companies and computers (`shell/Switcher.kt`) has 40 dp, as DESIGN.md says.
- One test: `./gradlew :shared:jvmTest --tests '*RunsTest*'`. For pictures set `ZEROHEAD_SCREENSHOTS=<folder>`, and look at them.
- `compileKotlinIosSimulatorArm64` finds what the JVM allows and the iPhone does not. It works on Linux.

## Rules

- **Approve** stands only where everything it allows is on the screen. Check `canApprove` in `screens/approvals/ApprovalBody.kt`. Unknown fields and incomplete requests must never get a yes.
- What does nothing yet is not drawn, or says so.
- A state is always in words. A dot, a colour or a character only repeats it.
- No Material component and no Compose dialog. `Sheet` and `Menu` are the only things over a page.
- No password, code or key in `rememberSaveable`, a log or a test's text.
- Warnings are errors.

## The account

Only phones and access through Connect require an account. `SignedIn.kt` remembers the desktop choice. A signed removal locks the app across restarts. A sign-out or a signed close offers **Skip sign-in** and asks before releasing a `signed_out` or `closed` hold. Only a new first entry made here can add an existing unclaimed computer automatically. See `SignedInTest` and `JourneysEndToEndTest`.

`data/Account.kt` says where the app is (`Stage`), and `account/` does the work (`connect/PROTOCOL.md` §17 and §18). The desktop app uses the same.

- **Connect is never believed.** `Joiner` and `Approver` keep the first answer and make the number once. When a value changes later, when the app was closed while comparing, or after a no, the request is over and its keys are never offered again.
- **A name that only Connect gives is not shown as true.** A request is "A new device" until the device itself has shown its offer with the number.
- **A recovery code fits one list,** the one that its first device began. Compare it with `Entering.checkCode` before anything of a list is shown.
- **`Member.change` is the only way to sign.** It compares the service's list with the own one, asks the service without a signature, signs with one question, saves, and sends the same bytes until the outcome is known. Never sign beside it.
- **Nothing Connect says wipes anything.** Keys and the list go only with a signed end or the person's own sign-out. Signing in again makes its keys in the other place (`Platform.keys(spare)`, saved with the membership and with the sign-in), and the old ones go once the device is in.
- **`ServiceError.definite`** says whether an answer is about what was sent. A plain `401`, `403` or `404` is not: what was signed is kept and asked for again. Every refused entry stays in `refused` (`SavedMembership`, and `SavedEntering` for the way back in), goes out with the same bytes the next time, and is told to the person when it turns up in the list. When the old bytes take more away than the person wants now, `TakesMore` says so before they go.
- **What the person saw is what is signed.** Removing devices and getting back in go by the list that was on the screen. When it changed, `ListChanged` shows the new one, with what is new marked. What a device brought in later is asked of the list (`broughtBy`), which knows who signed each entry, also of devices that are gone.
- **`Member.attach` is the only place that trusts a list for the zerohead beside the app.** By then the list has that computer. `SavedMembership.attach` keeps the person's yes for one server ID, and what was cut short before its entry was signed is dropped, so that the page asks again (`dropUnsigned`).
- **A computer in another account** moves with `anew` in `account.host_offer`, only after the person at it said yes. It stays in the other account until `account.attach`. That is so for a link from before there were lists too: after a yes its credential and key are never used here.
- **A no counts at once.** `Approver.refuse` ends the request here first, and goes on telling Connect behind it.
- **The way from before there were lists** goes back only to the computer that this phone had open, with the key it kept. A phone that signed in with a password has only its session, and Connect ends that when another device is removed. Then it signs in again and forgets nothing (`Account.signInAgain`). A phone already paired by code instead keeps its own credential for one computer (§10). New devices use account approval.
- **A zerohead that the desktop app cannot open** is an `Already` (`desktop/ServerSetUp.kt`): older, stopped, started by hand, or in a Linux on Windows. Then nothing offers to set one up or to take a file, except in Windows itself beside one in Linux that does not answer. An older one updates itself with its own `zerohead update`, which waits for its agents.
- **The recovery code** is only in `Account.newCode`, which gives it only while the list has its key: a code goes with its key everywhere (`FreshCode`), and one that did not come to count is never shown. A screen that shows or takes it calls `KeepScreenPrivate()`.
- Classes with a credential have their own `toString()` without it.
- `platform/SigningKeys.kt` is what each system implements. `StandInConnect` in the tests answers as the service does, and can lie or lose an answer: a new step gets a test for each value that it could change.
