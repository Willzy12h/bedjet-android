# Privacy policy

*Updated 1 January 2027*

Nocturne is an open-source Android app for controlling a BedJet 3 over Bluetooth. This policy explains what it
does with your information. The short version: **everything stays on your phone, and nothing is sent to us or
anyone else.**

## What Nocturne doesn't do

- It has no internet permission, so it cannot send or receive anything over the internet.
- It has no account, sign-in, server or cloud storage.
- It contains no analytics, advertising, tracking or crash-reporting libraries. If it crashes, it keeps the last
  crash trace on your phone only (see below).
- It does not sell, share or transfer any data. The developer never receives any of it.

## What it keeps on your phone

Stored in Nocturne's private app storage, which Android keeps away from other apps:

- your night profiles, presets, widget and app settings;
- the BedJet you chose (its Bluetooth address and name) and what was in the BedJet programme slot before Nocturne
  first used it;
- a history of nights the BedJet ran (times, modes, temperatures and changes), plus your optional comfort and bedding check-ins, kept for the period you choose in
  Settings (7, 30, 90 or 365 days), and an in-app log of the notifications it showed;
- automatic and manual backup snapshots.

Deleting sleep history also removes saved nights from Nocturne's own snapshots. A night still running or
being ended is kept. Shortening retention removes older nights from these copies too. If deletion is interrupted,
the app resumes it and pauses backup and restore until it finishes. Previously exported files remain under your
control. Health Connect keeps its own records.

Uninstalling Nocturne deletes all of this. You can also delete sleep history in Settings at any time.

## Information it reads

- **Bluetooth**: it scans for and connects to your BedJet. Scanning is declared as not used to work out your
  location, and Nocturne doesn't record other nearby devices.
- **Your next alarm**: it reads the time of the next alarm, and which app set it, from Android so it can plan the
  night. It doesn't read or change your alarms in the clock app. It keeps a short list of the apps Android has named
  as setting your next alarm, so it can offer them in Settings; that list stays on the phone and isn't backed up.
- **Names and icons of your apps**: to let you choose which apps' alarms count, Nocturne can see the apps on your
  home screen. It uses this only to show an app's name and icon and whether the app asks to set alarms. It doesn't
  read anything from those apps, and nothing leaves the phone.
- **Health Connect (optional, off by default)**: on Android 14 or later, Nocturne can read sleep sessions and stages from
  your tracker. If you enable the overlay and grant sleep read permission, it refreshes these records when you open
  or return to Tonight or Night history, and when you change the dates shown. Nocturne compares them with your BedJet
  nights in memory. It neither saves them nor
  writes to Health Connect. Turn off the overlay to stop reading, or revoke sleep access in Health Connect’s app
  permissions. Betas before 1.1.0-beta.4 could write finished BedJet programmes there. Those records stay in Health
  Connect until you remove them.
- **Companion device presence (optional)**: if you allow it, Android tells Nocturne when your BedJet is in range so
  the widget can check for an update while the screen is on. Nocturne counts shared checks locally.
  The optional recording below can include a check and its result.
- **The last crash**: if Nocturne crashes, it saves the error's technical trace (the time, the app version and the
  code that failed) in its own storage, replacing any earlier one. It stays in app storage and is excluded from backups. The diagnostics export selects only Nocturne code locations from this trace.

## Optional Bluetooth activity

Recording is off by default. If you start a recording, Nocturne keeps up to 1,200 recent events on this phone
for up to 12 hours of activity. Events include local connection identifiers, command types, results, retries,
app visibility and screen state. Timings are relative unless you choose to include exact UTC times. Either
can reveal a routine. The recording excludes device names and addresses, raw packets, alarm settings and
health records. It is separate from backups and the regular diagnostics export.

You can stop, review and delete the recording. Nocturne clears it on the next use after a phone restart or
24 hours from the start of recording. A text copy you choose to save stays where you saved it. Check the
contents before sharing.

## Files you export

Backups, history exports and diagnostics are only written when you ask, to a location you pick. Once saved, those
files are under your control. A diagnostics file contains phone and Bluetooth state, numbered device labels, programme confidence, the alarm source package, relative timings, event types and Nocturne crash code locations. You can include exact alarm times for a timing investigation. Nocturne shows the complete report for you to review before you choose a file. It saves the copy you reviewed. It contains no Health Connect data. Nothing is sent anywhere unless you share the file yourself.

## Children

Nocturne isn't directed at children and doesn't knowingly collect anything from anyone.

## Changes and contact

Any change to this policy will be made in this file in the
[GitHub repository](https://github.com/Willzy12h/bedjet-android), where you can also open an issue with questions.
