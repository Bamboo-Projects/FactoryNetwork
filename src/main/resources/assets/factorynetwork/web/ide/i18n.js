/* SPDX-License-Identifier: MIT
 * The page is written in German; every other language of the game gets the
 * English text. language.js beside it is written by the game when it opens the
 * editor and says which one the player chose. */
(function () {
  'use strict';
  const english = {
    "PROGRAMMIERTER MATERIALFLUSS": "PROGRAMMED MATERIAL FLOW",
    "Verbinde …": "Connecting …",
    "Speichern": "Save",
    "Prüfen": "Check",
    "Übernehmen": "Apply",
    "Zurück": "Back",
    "Entwurf an den Server senden · Strg+S": "Send the draft to the server · Ctrl+S",
    "Gesamtes Projekt prüfen · Strg+Umschalt+B": "Check the whole project · Ctrl+Shift+B",
    "Entwurf im Controller übernehmen · Strg+Eingabe": "Apply the draft in the controller · Ctrl+Enter",
    "Entwurf senden und zum Spiel zurückkehren": "Send the draft and return to the game",
    "Projektdateien": "Project files",
    "PROJEKT": "PROJECT",
    "Projekt": "Project",
    "Aktive Datei umbenennen": "Rename the active file",
    "Aktive Datei löschen": "Delete the active file",
    "Neue Datei": "New file",
    "Warte auf das Projekt aus dem Terminal.": "Waiting for the project from the terminal.",
    "Alle .mf-Dateien bilden gemeinsam ein Programm.": "All .mf files together form one program.",
    "NAMEN IM NETZ": "NAMES IN THE NETWORK",
    "Noch keine Verbindung.": "No connection yet.",
    "Codeeditor": "Code editor",
    "Geöffnete Dateien": "Open files",
    "Kein Projekt geöffnet": "No project open",
    "Projekt wird geladen …": "Loading project …",
    "Projektprüfung": "Project check",
    "Probleme": "Problems",
    "Ausgabe": "Output",
    "Warte auf Projekt": "Waiting for project",
    "Warte auf Projekt …": "Waiting for project …",
    "Hier erscheinen die Meldungen der Projektprüfung.": "The messages of the project check appear here.",
    "Zeile 1, Spalte 1": "Line 1, column 1",
    "Strg+S Speichern · Strg+Eingabe Übernehmen · Strg+F Suchen": "Ctrl+S Save · Ctrl+Enter Apply · Ctrl+F Find",
    "Neue Programmdatei": "New program file",
    "Dateiname oder Ordner/Dateiname": "File name or folder/file name",
    "verarbeitung/ofen.mf": "processing/furnace.mf",
    "Kleinbuchstaben, Zahlen und Unterstriche; Endung .mf.": "Lowercase letters, digits and underscores; ending .mf.",
    "Abbrechen": "Cancel",
    "Anlegen": "Create",
    "Datei löschen": "Delete file",
    "Die Datei wird aus dem Entwurf entfernt. Das laufende Programm ändert sich erst mit Übernehmen.": "The file is removed from the draft. The running program only changes when you apply.",
    "Keine Verbindung zum Spiel. Öffne den Editor über ein Factory-Network-Terminal.": "No connection to the game. Open the editor through a Factory Network terminal.",
    "Nachricht konnte nicht übertragen werden: {0}": "The message could not be sent: {0}",
    "Die Änderung konnte nicht übernommen werden.": "The change could not be applied.",
    "Diese Datei wird gerade von {0} bearbeitet.": "{0} is currently editing this file.",
    "Keine Verbindung zum Controller.": "No connection to the controller.",
    "Keine Datei geöffnet.\nWähle eine Datei im Projektbaum.": "No file open.\nChoose a file in the project tree.",
    "Warte auf das Projekt aus dem Terminal.\nHier werden ausschließlich echte Projektdaten angezeigt.": "Waiting for the project from the terminal.\nOnly real project data is shown here.",
    "Bearbeitet von {0}": "Edited by {0}",
    "Keine Datei geöffnet": "No file open",
    "Zeile {0}, Spalte {1}": "Line {0}, column {1}",
    "{0} Zeilen": "{0} lines",
    "Entwurf noch nicht gespeichert": "Draft not saved yet",
    "Tab schließen · Entwurf bleibt erhalten": "Close tab · the draft is kept",
    "{0} schließen": "Close {0}",
    "Noch keine Rückmeldung des Controllers.": "No reply from the controller yet.",
    "Warte auf die Projektprüfung aus dem Spiel.": "Waiting for the project check from the game.",
    "Änderungen werden geprüft …": "Checking changes …",
    "Keine Probleme gefunden. Übernehmen aktiviert diesen Entwurf im Controller.": "No problems found. Apply activates this draft in the controller.",
    "Controller verbunden": "Controller connected",
    "Nicht verbunden": "Not connected",
    "Wird übernommen …": "Applying …",
    "{0} Fehler verhindern die Übernahme.": "Errors preventing the draft from being applied: {0}",
    "Prüfung ausstehend": "Check pending",
    "Warte auf Speicherbestätigung …": "Waiting for the save confirmation …",
    "Entwurf geändert": "Draft changed",
    "Entwurf entspricht dem laufenden Programm": "The draft matches the running program",
    "Entwurf noch nicht übernommen": "Draft not applied yet",
    "Connectoren": "Connectors",
    "Anzeigen": "Displays",
    "Anzeige": "Display",
    "Keine benannten Geräte gemeldet.": "No named devices reported.",
    "Datei umbenennen": "Rename file",
    "Umbenennen": "Rename",
    "„{0}“ aus dem Projekt entfernen?": "Remove “{0}” from the project?",
    "Ungültiger Dateiname. Beispiel: verarbeitung/ofen.mf": "Invalid file name. Example: processing/furnace.mf",
    "Diese Datei existiert bereits.": "This file already exists.",
    "Die Datei kann gerade nicht geändert werden. Prüfe, ob ein anderer Spieler sie bearbeitet.": "The file cannot be changed right now. Check whether another player is editing it.",
    "{0} im verbundenen Netz": "{0} in the connected network",
    "Der Codeeditor konnte nicht geladen werden. {0}": "The code editor could not be loaded. {0}",
    "Monaco fehlt.": "Monaco is missing.",
    "Kein Controller verbunden.\nÖffne den Editor über ein Factory-Network-Terminal im Spiel.": "No controller connected.\nOpen the editor through a Factory Network terminal in the game.",
    "Noch keine Projektdaten empfangen. Die Browseransicht allein verbindet sich nicht mit einer Welt.": "No project data received yet. The browser view alone does not connect to a world.",
    "Ein Projekt braucht zwischen 1 und 128 Dateien.": "A project needs between 1 and 128 files.",
    "Ungültiger Dateiname: {0}": "Invalid file name: {0}",
    "Dateiinhalt muss Text sein: {0}": "File content must be text: {0}",
    "Die Datei ist zu lang (höchstens 65.536 Zeichen): {0}": "The file is too long (at most 65,536 characters): {0}",
    "Der Entwurf überschreitet 256 KiB. Teile ihn auf mehrere Controller auf.": "The draft exceeds 256 KiB. Split it across several controllers."
  };
  const german = (window.fnLanguage || 'de').startsWith('de');
  /** The text in the player's language; {0}, {1} … stand for the values. */
  window.fnText = (text, ...values) => (german ? text : english[text] || text)
    .replace(/\{(\d)\}/g, (whole, index) => index < values.length ? values[index] : whole);
  if (german || typeof document === 'undefined') return;
  document.documentElement.lang = 'en';
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  for (let node = walker.nextNode(); node; node = walker.nextNode()) {
    const text = node.nodeValue.trim();
    if (english[text]) node.nodeValue = node.nodeValue.replace(text, () => english[text]);
  }
  for (const attribute of ['title', 'aria-label', 'placeholder']) {
    for (const element of document.querySelectorAll('[' + attribute + ']')) {
      element.setAttribute(attribute, fnText(element.getAttribute(attribute)));
    }
  }
})();
