package app.qincontacts;

import android.Manifest;
import android.accounts.Account;
import android.content.ContentProviderOperation;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.GroupMembership;
import android.provider.ContactsContract.CommonDataKinds.Photo;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.Groups;
import android.provider.ContactsContract.RawContacts;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Everything read from or written to the phone's contacts database. Call off the main thread. */
final class Store {
    private Store() {}

    static final String GOOGLE = "com.google";
    /** Account types that mean "only on this phone", besides no account at all. */
    private static final String LOCAL = "(" + RawContacts.ACCOUNT_TYPE + " IS NULL OR "
            + RawContacts.ACCOUNT_TYPE + " IN ('com.android.localphone','vnd.sec.contact.phone'))"
            + " AND " + RawContacts.DELETED + "=0";

    static final class Person {
        long id;
        String key, name, photo, number, label;
        boolean starred;

        Uri uri() {
            return ContactsContract.Contacts.getLookupUri(id, key);
        }
    }

    static final class Raw {
        long id;
        String type, account;

        boolean google() {
            return GOOGLE.equals(type);
        }

        boolean local() {
            return type == null || type.equals("com.android.localphone") || type.equals("vnd.sec.contact.phone");
        }
    }

    static boolean has(Context c, String permission) {
        return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canRead(Context c) {
        return has(c, Manifest.permission.READ_CONTACTS);
    }

    /** All contacts, or those matching [query] by name, number, email or company. */
    static List<Person> people(Context c, String query, String selection) {
        List<Person> out = new ArrayList<>();
        if (!canRead(c)) return out;
        Uri uri = query.isEmpty() ? ContactsContract.Contacts.CONTENT_URI
                : Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(query));
        String[] cols = {"_id", "lookup", "display_name", "photo_thumb_uri", "starred"};
        try (Cursor q = c.getContentResolver().query(uri, cols, selection, null, "sort_key")) {
            while (q != null && q.moveToNext()) {
                Person p = new Person();
                p.id = q.getLong(0);
                p.key = q.getString(1);
                p.name = q.getString(2) == null ? "(No name)" : q.getString(2);
                p.photo = q.getString(3);
                p.starred = q.getInt(4) != 0;
                out.add(p);
            }
        }
        return out;
    }

    /** One row per phone number, for apps that ask to pick one. */
    static List<Person> numbers(Context c, String query) {
        List<Person> out = new ArrayList<>();
        if (!canRead(c)) return out;
        Uri uri = query.isEmpty() ? ContactsContract.CommonDataKinds.Phone.CONTENT_URI : Uri.withAppendedPath(
                ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(query));
        String[] cols = {"_id", "display_name", "photo_thumb_uri", "data1", "data2", "data3"};
        try (Cursor q = c.getContentResolver().query(uri, cols, null, null, "sort_key")) {
            while (q != null && q.moveToNext()) {
                Person p = new Person();
                p.id = q.getLong(0);                  // the data row, not the contact
                p.name = q.getString(1) == null ? "(No name)" : q.getString(1);
                p.photo = q.getString(2);
                p.number = q.getString(3);
                p.label = String.valueOf(ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                        c.getResources(), q.getInt(4), q.getString(5)));
                out.add(p);
            }
        }
        return out;
    }

    static List<Raw> raws(Context c, long contactId) {
        List<Raw> out = new ArrayList<>();
        String[] cols = {RawContacts._ID, RawContacts.ACCOUNT_TYPE, RawContacts.ACCOUNT_NAME};
        try (Cursor q = c.getContentResolver().query(RawContacts.CONTENT_URI, cols,
                RawContacts.CONTACT_ID + "=? AND " + RawContacts.DELETED + "=0",
                new String[]{String.valueOf(contactId)}, null)) {
            while (q != null && q.moveToNext()) {
                Raw r = new Raw();
                r.id = q.getLong(0);
                r.type = q.getString(1);
                r.account = q.getString(2);
                out.add(r);
            }
        }
        return out;
    }

    /** The copy that editing changes: Google first, then the phone's. Other apps' copies are theirs. */
    static Raw editable(List<Raw> raws) {
        for (Raw r : raws) if (r.google()) return r;
        for (Raw r : raws) if (r.local()) return r;
        return null;
    }

    /** The labels given to each contact, as "College, Family", by contact id. */
    static java.util.Map<Long, String> labels(Context c) {
        java.util.Map<Long, String> out = new java.util.HashMap<>();
        java.util.Map<Long, String> titles = new java.util.HashMap<>();
        try (Cursor q = c.getContentResolver().query(ContactsContract.Groups.CONTENT_URI,
                new String[]{"_id", "title"}, "deleted=0 AND auto_add=0 AND favorites=0", null, null)) {
            while (q != null && q.moveToNext()) {
                String t = q.getString(1);
                if (t != null && !t.equals("My Contacts") && !t.startsWith("Starred in")) titles.put(q.getLong(0), t);
            }
        }
        if (titles.isEmpty()) return out;
        try (Cursor q = c.getContentResolver().query(ContactsContract.Data.CONTENT_URI,
                new String[]{"contact_id", "data1"}, "mimetype=?",
                new String[]{ContactsContract.CommonDataKinds.GroupMembership.CONTENT_ITEM_TYPE}, null)) {
            while (q != null && q.moveToNext()) {
                String t = titles.get(q.getLong(1));
                if (t == null) continue;
                String had = out.get(q.getLong(0));
                if (had == null) out.put(q.getLong(0), t);
                else if (!(", " + had + ", ").contains(", " + t + ", ")) out.put(q.getLong(0), had + ", " + t);
            }
        }
        return out;
    }

    // ---- Google account ----

    /** Google accounts that already have something in the contacts database. */
    static Set<String> googleAccounts(Context c) {
        Set<String> out = new LinkedHashSet<>();
        String chosen = Prefs.account(c);
        if (chosen != null && !chosen.isEmpty()) out.add(chosen);
        if (!canRead(c)) return out;
        for (Uri uri : new Uri[]{Groups.CONTENT_URI, RawContacts.CONTENT_URI, ContactsContract.Settings.CONTENT_URI}) {
            try (Cursor q = c.getContentResolver().query(uri, new String[]{"account_name"},
                    "account_type=?", new String[]{GOOGLE}, null)) {
                while (q != null && q.moveToNext()) {
                    if (q.getString(0) != null) out.add(q.getString(0));
                }
            }
        }
        return out;
    }

    static boolean syncOn(String account) {
        return ContentResolver.getMasterSyncAutomatically()
                && ContentResolver.getSyncAutomatically(new Account(account, GOOGLE), ContactsContract.AUTHORITY);
    }

    static void syncNow(String account) {
        android.os.Bundle b = new android.os.Bundle();
        b.putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true);
        b.putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true);
        ContentResolver.requestSync(new Account(account, GOOGLE), ContactsContract.AUTHORITY, b);
    }

    private static int count(Context c, String selection, String[] args) {
        try (Cursor q = c.getContentResolver().query(RawContacts.CONTENT_URI,
                new String[]{RawContacts._ID}, selection, args, null)) {
            return q == null ? 0 : q.getCount();
        }
    }

    /** Changes to [account] that have not reached Google yet. */
    static int waiting(Context c, String account) {
        if (!canRead(c)) return 0;
        return count(c, RawContacts.ACCOUNT_TYPE + "=? AND " + RawContacts.ACCOUNT_NAME + "=? AND "
                + RawContacts.DIRTY + "=1", new String[]{GOOGLE, account});
    }

    static int phoneOnly(Context c) {
        return canRead(c) ? count(c, LOCAL, null) : 0;
    }

    /** The group that puts a contact under "Contacts" rather than "Other contacts" at Google. */
    static long defaultGroup(Context c, String account) {
        String[] cols = {Groups._ID, Groups.AUTO_ADD, Groups.SYSTEM_ID, Groups.TITLE};
        long fallback = -1;
        try (Cursor q = c.getContentResolver().query(Groups.CONTENT_URI, cols,
                Groups.ACCOUNT_TYPE + "=? AND " + Groups.ACCOUNT_NAME + "=? AND " + Groups.DELETED + "=0",
                new String[]{GOOGLE, account}, null)) {
            while (q != null && q.moveToNext()) {
                if (q.getInt(1) != 0) return q.getLong(0);
                if ("Contacts".equals(q.getString(2)) || "My Contacts".equals(q.getString(3))) fallback = q.getLong(0);
            }
        }
        return fallback;
    }

    /**
     * Moves phone-only contacts into [account]. Each one is copied and its original removed in a
     * single batch, so a failure leaves that contact where it was. Returns {moved, failed}.
     */
    static int[] moveToGoogle(Context c, String account) {
        ContentResolver r = c.getContentResolver();
        List<Long> ids = new ArrayList<>();
        try (Cursor q = r.query(RawContacts.CONTENT_URI, new String[]{RawContacts._ID}, LOCAL, null, null)) {
            while (q != null && q.moveToNext()) ids.add(q.getLong(0));
        }
        long group = defaultGroup(c, account);
        int moved = 0, failed = 0;
        for (long id : ids) {
            try {
                move(r, id, account, group);
                moved++;
            } catch (Exception e) {
                failed++;
            }
        }
        return new int[]{moved, failed};
    }

    private static void move(ContentResolver r, long id, String account, long group) throws Exception {
        ArrayList<ContentProviderOperation> ops = new ArrayList<>();
        ContentValues head = new ContentValues();
        head.put(RawContacts.ACCOUNT_TYPE, GOOGLE);
        head.put(RawContacts.ACCOUNT_NAME, account);
        Uri old = ContentUris.withAppendedId(RawContacts.CONTENT_URI, id);
        try (Cursor q = r.query(old, new String[]{RawContacts.STARRED, RawContacts.CUSTOM_RINGTONE,
                RawContacts.SEND_TO_VOICEMAIL}, null, null, null)) {
            if (q != null && q.moveToFirst()) {
                head.put(RawContacts.STARRED, q.getInt(0));
                head.put(RawContacts.CUSTOM_RINGTONE, q.getString(1));
                head.put(RawContacts.SEND_TO_VOICEMAIL, q.getInt(2));
            }
        }
        ops.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI).withValues(head).build());
        try (Cursor q = r.query(Data.CONTENT_URI, null, Data.RAW_CONTACT_ID + "=?",
                new String[]{String.valueOf(id)}, null)) {
            if (q == null) throw new IOException("cannot read contact " + id);
            while (q.moveToNext()) {
                String mime = q.getString(q.getColumnIndexOrThrow(Data.MIMETYPE));
                if (GroupMembership.CONTENT_ITEM_TYPE.equals(mime)) continue;   // groups belong to one account
                ContentValues v = new ContentValues();
                v.put(Data.MIMETYPE, mime);
                v.put(Data.IS_PRIMARY, q.getInt(q.getColumnIndexOrThrow(Data.IS_PRIMARY)));
                v.put(Data.IS_SUPER_PRIMARY, q.getInt(q.getColumnIndexOrThrow(Data.IS_SUPER_PRIMARY)));
                for (int n = 1; n <= 15; n++) {
                    int col = q.getColumnIndex("data" + n);
                    if (col < 0 || q.isNull(col)) continue;
                    // data14 of a photo names a file owned by the old contact.
                    if (Photo.CONTENT_ITEM_TYPE.equals(mime) && n == 14) continue;
                    if (q.getType(col) == Cursor.FIELD_TYPE_BLOB) v.put("data" + n, q.getBlob(col));
                    else v.put("data" + n, q.getString(col));
                }
                if (Photo.CONTENT_ITEM_TYPE.equals(mime)) {
                    byte[] full = fullPhoto(r, old);
                    if (full != null) v.put(Photo.PHOTO, full);
                }
                ops.add(ContentProviderOperation.newInsert(Data.CONTENT_URI)
                        .withValueBackReference(Data.RAW_CONTACT_ID, 0).withValues(v).build());
            }
        }
        if (group >= 0) ops.add(membership(group).withValueBackReference(Data.RAW_CONTACT_ID, 0).build());
        ops.add(ContentProviderOperation.newDelete(old).build());
        r.applyBatch(ContactsContract.AUTHORITY, ops);
    }

    static ContentProviderOperation.Builder membership(long group) {
        return ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValue(Data.MIMETYPE, GroupMembership.CONTENT_ITEM_TYPE)
                .withValue(GroupMembership.GROUP_ROW_ID, group);
    }

    /** The large photo, if there is one and it is small enough to hand back to the provider. */
    private static byte[] fullPhoto(ContentResolver r, Uri raw) {
        Uri u = Uri.withAppendedPath(raw, RawContacts.DisplayPhoto.CONTENT_DIRECTORY);
        try (AssetFileDescriptor fd = r.openAssetFileDescriptor(u, "r")) {
            if (fd == null) return null;
            try (InputStream in = fd.createInputStream()) {
                byte[] b = read(in);
                return b.length > 0 && b.length < 600_000 ? b : null;
            }
        } catch (Exception e) {
            return null;
        }
    }

    static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    /** Writes every contact into one .vcf file. Returns how many. */
    static int export(Context c, Uri to) throws IOException {
        int n = 0;
        try (OutputStream out = c.getContentResolver().openOutputStream(to, "wt")) {
            if (out == null) throw new IOException("cannot open file");
            for (Person p : people(c, "", null)) {
                Uri card = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_VCARD_URI, p.key);
                try (InputStream in = c.getContentResolver().openInputStream(card)) {
                    if (in == null) throw new IOException("cannot read " + p.name);
                    out.write(read(in));
                    n++;
                }
            }
        }
        return n;
    }
}
