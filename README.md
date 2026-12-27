# Contacts

A contacts app for the Qin F21 Pro, in the same theme as the other apps. Modelled on
[LineageOS Contacts](https://github.com/LineageOS/android_packages_apps_Contacts) (Apache-2.0),
rewritten as a small plain-Java app.

## Google account
1. Android Settings > Accounts > Add account > Google, and sign in.
2. In that account's sync settings, turn **Contacts** on.
3. In this app: Organize > **Save new contacts to** > your address.
4. Optional: Organize > **Export to file** for a backup, then **Move phone contacts** to move
   the ones that are only on the phone.

Android's Google sync does the uploading, so no API key or Cloud project is needed. Check at
https://contacts.google.com.

## Keys
OK opens, Call calls the highlighted contact, hold # (or Menu) for options.

## Not included
vCard and SIM import, merging duplicates (use contacts.google.com), video calls.

## Builds
A push to `main` builds a signed release. It needs the repository secrets `KEYSTORE_BASE64`,
`KEYSTORE_PASSWORD` and `KEY_ALIAS`.
