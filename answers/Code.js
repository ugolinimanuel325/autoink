/**
 * Hands Claude's answers to the AutoInk app on the tablet.
 * It only reads, and only the text files in the one Drive folder named here.
 */
var FOLDER = 'FOLDER_ID';

function doGet(e) {
  var since = e && e.parameter && e.parameter.since;
  if (!since) return page();
  var from = new Date(Number(since)), out = [];
  var files = DriveApp.getFolderById(FOLDER).searchFiles("modifiedDate > '" + from.toISOString().slice(0, 19) + "'");
  while (files.hasNext() && out.length < 50) {
    var f = files.next();
    if (f.isTrashed() || f.getDateCreated() <= from || f.getSize() > 200000) continue;
    out.push({ id: f.getId(), time: f.getDateCreated().getTime(), text: f.getBlob().getDataAsString('UTF-8') });
  }
  out.sort(function (a, b) { return a.time - b.time; });
  return ContentService.createTextOutput(JSON.stringify({ autoink: 1, now: Date.now(), answers: out }))
    .setMimeType(ContentService.MimeType.JSON);
}

/** What a browser shows: one button that connects the app. */
function page() {
  DriveApp.getFolderById(FOLDER).getName(); // asks for the permission and fails here if the folder is gone
  var to = 'autoink://connect?to=' + encodeURIComponent(ScriptApp.getService().getUrl());
  return HtmlService.createHtmlOutput(
    '<body style="font:18px sans-serif;color:#1b2a41;background:#e7ecf2;margin:0;padding:15vh 24px;text-align:center">' +
    '<h1 style="font-family:serif;font-size:34px">AutoInk</h1><p>Open this page on the tablet and tap the button.</p>' +
    '<p><a target="_top" href="' + to + '" style="display:inline-block;margin:16px;padding:14px 26px;border-radius:14px;background:#ffe14d;color:#1b2a41;text-decoration:none;font-weight:bold">Connect AutoInk</a></p>' +
    '<p style="color:#5d6b80;font-size:15px">If nothing happens: copy the address of this page, then tap Settings, Claude on the page in AutoInk.</p></body>')
    .setTitle('AutoInk').addMetaTag('viewport', 'width=device-width, initial-scale=1');
}
