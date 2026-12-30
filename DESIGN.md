# Design

What AutoInk should feel like, and the rules that keep it that way. Read this before you change anything that can be seen or touched. If a change needs a new rule, change this file in the same commit.

**In one sentence:** a sheet of paper on a tidy desk, with the pens lying next to it.

## Principles

1. **The paper is the app.** It fills the whole screen. Everything else floats on it and is small. Nothing ever pushes the paper aside or makes it jump. A page starts just below the bar, so the bar never covers the first line.
2. **The pen is ink, the finger is a hand.** The pen writes, marks, erases and circles. Fingers hold the paper and the things on it: they move, zoom and drag. A resting hand does nothing, but a finger that means it works at once, also right after the pen.
3. **Nothing to save, nothing to wait for.** No save button, no spinner, no page that loads. While something is being made ready, show the last good picture of it. Never show a gap.
4. **One place for each thing.** The bar holds what is needed within a line of writing. The desk holds the notes. Settings hold what is needed once a month. When something new comes, first ask what it can replace. The bar stays short: one row on a tablet, no second level.
5. **Every tool is always one tap away.** The bar never hides, folds or changes while somebody writes or while a tool is in use. The tool in the hand is marked, the others stay where they are, so the hand learns the places. The eraser is only borrowed: 0.6 seconds after it has taken something, the last tool is back in the hand.
6. **Quiet until something is wrong.** Normal work is not reported: no "saved", no "sent". What needs the person is a coloured slip under the bar. It leaves when the pen lands, and one yellow point on the settings remains; a tap there shows it again. A slip says what happened and what a tap does.
7. **Plain words.** Short everyday words, the same word for the same thing everywhere: note, folder, desk, paper. A button says what it does. An error says what happened to the notes first, because that is the question people have.
8. **What is written is never at risk.** What belongs to a note is kept by itself, also the date it was made and the last change. Ink is on the tablet a quarter of a second after the pen lifts. Undo works for everything on the paper. Only deleting a note asks first.

9. **Claude is a guest on the paper.** It writes with a pen of its own: single violet lines, never a picture, a box or a bubble. It writes only when asked, only in free places, and never changes, covers or erases what the person wrote. It can erase only its own violet lines. What it wrote is ink like all other: it can be moved, copied and undone, and one touch of the eraser takes a whole remark.

## Look

All values live in `Look.java`. No colour, size of type or shape is written anywhere else.

| | Value | Used for |
|---|---|---|
| Ink | `#1B2A41` | text and icons |
| Soft | `#5D6B80` | second lines, things that are less important |
| Paper | `#FFFFFF` | the page, bars, menus, cards |
| Desk | `#E7ECF2` | behind the notes |
| Line | `#D9E0E8` | the fine edge of paper that lies on something |
| Blue | `#2447B5` | the one accent: a selection, the invitation to connect Drive |
| Marker | `#FFE14D` | what is chosen, and a waiting update |
| Warning | `#B3261E` | only when something is wrong |
| Violet | `#7B3FB5` | only Claude: its ink and the message that it wrote something |

- **The marker is the signature.** Whatever is chosen (a pen, a folder, the main answer to a question) looks as if somebody had gone over it with a yellow highlighter: a slightly uneven stroke, never a neat box. Nothing else may use that shape.
- **Two typefaces.** Serif bold for names, the words the person gave: notes, folders as titles, headings. Sans for everything the app says. Sizes: 34 for the desk, 22 for a sheet, 16 for names and rows, 13 to 15 for second lines.
- **Paper lies on things.** White, a fine line and a soft shadow. Corners: 10 for note cards, 14 for slips, 16 for bars, 20 for menus. The higher it floats, the rounder it is.
- **Icons** are drawn on a 24 grid with a 1.7 line, round ends and no filling. A pen is shown as the line it draws, in its own colour. Every icon has a spoken name.
- **Space** goes in steps of 4. Anything to tap is at least 44 high. The bar is exactly that high.
- **Movement** is a fade of 140 ms, to show where something went. Nothing bounces, nothing waits for an animation.

## The parts

- **Paper** (`InkView`, `Tiles`): white with faint 5 mm squares, or plain. It grows downwards without an end. The highlighter always lies under the writing, no matter which came first.
- **Bar** (`MainActivity`): left the way to the desk with the name and the date of the note, in the middle the tools, right the settings. In a narrow window the tools get a row of their own.
- **Desk** (`Library`): notes are sheets with a real picture of their writing, the newest first, with name, folder, date and last change. A new note is always the first, empty place. Folders are one level deep.
- **Sheet** (`Sheet`): every menu and every question. A title, then rows with a label and, if needed, a second line that says how it is now. No other kind of dialog.
- **Claude's hand** (`Hand`, `Reply`): letters and formulas as pen lines, capitals 9 points high, standing on the squares. A remark goes to the nearest free place; if that is far away, the same small number stands at both ends.
- **PDF** (`Pdf`): Claude and other readers are users as well. Real lines instead of pictures, the newest note first, and on every sheet one grey line that says which note it is, when it was made and when it was changed. The rulers at the edge are there so that Claude can say where something is.

## Before a change goes out

- Does the first word still land on the paper as fast as before? Writing speed goes before looks.
- Is there something that can go because of this?
- Does it look right upright, lying and in half the screen? The tests write pictures of all three to `/tmp/shots`.
- Does it work with a hand resting on the screen?
- Are all colours and sizes from `Look.java`, and all menus made with `Sheet`?
