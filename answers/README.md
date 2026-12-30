# Claude writes on the page

AutoInk puts all notes into one PDF in Google Drive. Claude reads it there and answers with a small file in the Drive folder `Answers`. The app cannot look into that folder by itself, so a small Google script in the same account hands the files to it. The script only reads, and only this folder.

## Set it up once

1. In Google Drive, make a folder `Answers` next to `AutoInk.pdf`. The last part of its address is its id.
2. Open [script.new](https://script.new), replace everything with [Code.js](Code.js), and put the id in the place of `FOLDER_ID`. Save.
3. **Deploy**, **New deployment**, the gear, **Web app**. Execute as **Me**, who has access **Anyone**. **Deploy**, then **Authorize access**. Google warns that it has not checked the app, because it is your own: **Advanced**, **Go to ...**, **Allow**.
4. Open the address of the web app on the tablet and tap **Connect AutoInk**.

"Anyone" is needed because the app has no Google sign-in. The address is long and random, so it is the key: whoever has it can read the answers, nothing else.

## What an answer looks like

A file of type `application/json` in the folder `Answers`, with any name:

```json
{"note": 1798562403276, "marks": [
  {"at": [60, 160, 200, 22], "mark": "wrong", "say": "The sign: $\\frac{Z_L - Z_0}{Z_L + Z_0}$"},
  {"at": [60, 210, 210, 20], "mark": "right"},
  {"say": "Next: the mesh equation."}]}
```

- `note`: the id in the grey line on top of the sheet. Without it, the note changed last is meant.
- `at`: x, y, width and height of the writing that is meant, in the numbers of the rulers in the PDF. The numbers on the left go on through all sheets of a note. A rough box is enough, it closes around the writing inside.
- `mark`: `wrong` underlines, `circle` circles, `right` ticks.
- `say`: short text for the nearest free place. Formulas in LaTeX between dollar signs, with every backslash doubled as always in JSON.
- `draw`: for a sketch, a list of lines `[[x, y, x, y, ...], ...]`. What is said in the same answer keeps clear of it.
- `erase`: beside `marks` or alone, takes away what Claude wrote earlier (version 2.3 and later). Either `"all"` for the whole note or a list of boxes:

```json
{"note": 1798562403276, "erase": [[60, 185, 220, 40]], "marks": [{"at": [60, 160, 200, 22], "say": "Better words"}]}
```

It erases first and then writes the marks, so one answer can replace a remark, and one undo brings the old one back. A line goes when its middle lies in a box and its ends reach at most 12 points out of it. If more than three quarters of a remark go, all of it goes. Only violet lines are ever erased, never the person's own ink.
