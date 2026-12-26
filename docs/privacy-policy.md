# Lipi for Android: privacy policy

Draft, not published yet.

Lipi turns your speech into text. It has no accounts, no analytics, no ads and no tracking, and it sends nothing to its makers.

## Where your voice becomes text

You choose this in Settings, under Speech:

- **This phone:** speech is turned into text on the phone. The recording and the text don't leave it.
- **Server, or a computer connected to it:** the recording goes to the Lipi server whose address you entered, and from there to the computer you picked. The text comes back to the phone. That server is yours, or belongs to whoever gave you its address and key. The connection is not encrypted by Lipi, so use it on your own network or a VPN.

If you choose to type on one of your computers, the text goes to that computer through the same server.

## What stays on your phone

In Lipi's private storage: your History (each recording, its text, and the name of the app it was typed into), your Dictionary, your settings, including the server's address and key, and the speech models. By default History keeps takes for 7 days and at most 200 of them; you can change this in Settings. Android backups are off, so none of it is copied to Google Drive or another phone.

## Downloads

Speech models are downloaded from Hugging Face (huggingface.co), whose servers see your IP address and the file you asked for, as with any download. Nothing about what you say is sent. Hugging Face's own policy: https://huggingface.co/privacy

## Permissions

- **Microphone:** to hear you, only while you dictate.
- **Accessibility service:** to show the bubble and type your words. It reads the field you're typing in and the text around the cursor. With no field selected, it looks for a text field on the screen, and keeps nothing of what it passes. What it reads is not sent anywhere. It never types into password fields. While the bubble's buttons show, it receives button presses, and acts on the volume keys only.
- **Foreground services:** so Android doesn't stop a recording or a download halfway.
- **Internet and network state:** to download models and to reach your server.
- **Keep awake and start at boot:** so a download can go on after a restart.
- **Seeing which apps you have:** so History can say where a take was typed.

## Deleting your data

Delete takes in History, words in the Dictionary and models in Speech models. Uninstalling Lipi deletes everything it kept on the phone. Recordings sent to a server follow that server's own History settings.
