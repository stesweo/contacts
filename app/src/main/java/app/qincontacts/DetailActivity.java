package app.qincontacts;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Event;
import android.provider.ContactsContract.CommonDataKinds.Note;
import android.provider.ContactsContract.CommonDataKinds.Organization;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal;
import android.provider.ContactsContract.CommonDataKinds.Website;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One contact: call and text, its details, and what can be done with it. */
public class DetailActivity extends Screen {
    private static final int ASK_RINGTONE = 1;

    private static final class Line {
        String kind, value, label;
    }

    private static final class Contact {
        long id;
        String key, name, photo, ringtone, tags;
        boolean starred;
        final List<Line> lines = new ArrayList<>();
        final Set<String> accounts = new LinkedHashSet<>();
        boolean google, editable;

        Uri uri() {
            return ContactsContract.Contacts.getLookupUri(id, key);
        }
    }

    private Contact shown;
    private LinearLayout page;

    static void call(android.app.Activity a, String number) {
        Uri u = Uri.fromParts("tel", number, null);
        boolean direct = Store.has(a, Manifest.permission.CALL_PHONE);
        a.startActivity(new Intent(direct ? Intent.ACTION_CALL : Intent.ACTION_DIAL, u));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Theme.surface);
        scroll.setVerticalScrollBarEnabled(false);
        page = Ui.column(this);
        page.setPadding(Theme.px(12), Theme.px(12), Theme.px(12), Theme.px(12));
        scroll.addView(page);
        setContentView(scroll);
        if (!Store.canRead(this)) requestPermissions(new String[]{Manifest.permission.READ_CONTACTS,
                Manifest.permission.WRITE_CONTACTS}, 1);
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    private void load() {
        Uri from = getIntent().getData();
        if (from == null || !Store.canRead(this)) return;
        io.execute(() -> {
            Contact c = read(from);
            ui.post(() -> {
                if (isDestroyed()) return;
                if (c == null) {
                    finish();           // deleted meanwhile
                    return;
                }
                shown = c;
                draw();
            });
        });
    }

    private Contact read(Uri from) {
        Uri contact = from;
        if (from.toString().contains("/raw_contacts/")) {
            contact = ContactsContract.RawContacts.getContactLookupUri(getContentResolver(), from);
        } else {
            Uri found = ContactsContract.Contacts.lookupContact(getContentResolver(), from);
            if (found != null) contact = found;
        }
        if (contact == null) return null;
        Contact c = new Contact();
        try (Cursor q = getContentResolver().query(contact, new String[]{"_id", "lookup", "display_name",
                "photo_uri", "starred", "custom_ringtone"}, null, null, null)) {
            if (q == null || !q.moveToFirst()) return null;
            c.id = q.getLong(0);
            c.key = q.getString(1);
            c.name = q.getString(2) == null ? "(No name)" : q.getString(2);
            c.photo = q.getString(3);
            c.starred = q.getInt(4) != 0;
            c.ringtone = q.getString(5);
        }
        c.tags = Store.labels(this).get(c.id);
        List<Store.Raw> raws = Store.raws(this, c.id);
        c.editable = Store.editable(raws) != null;
        for (Store.Raw r : raws) {
            if (r.google()) {
                c.google = true;
                c.accounts.add(r.account);
            } else if (r.local()) {
                c.accounts.add("This phone");
            }
        }
        Set<String> seen = new LinkedHashSet<>();
        try (Cursor q = getContentResolver().query(ContactsContract.Data.CONTENT_URI,
                new String[]{"mimetype", "data1", "data2", "data3", "data4"}, "contact_id=?",
                new String[]{String.valueOf(c.id)}, "is_super_primary DESC, is_primary DESC")) {
            while (q != null && q.moveToNext()) {
                String mime = q.getString(0), value = q.getString(1);
                int type = q.getInt(2);
                String custom = q.getString(3);
                Line l = new Line();
                l.value = value;
                if (Phone.CONTENT_ITEM_TYPE.equals(mime)) {
                    l.kind = "Phone";
                    l.label = String.valueOf(Phone.getTypeLabel(getResources(), type, custom));
                } else if (Email.CONTENT_ITEM_TYPE.equals(mime)) {
                    l.kind = "Email";
                    l.label = String.valueOf(Email.getTypeLabel(getResources(), type, custom));
                } else if (StructuredPostal.CONTENT_ITEM_TYPE.equals(mime)) {
                    l.kind = "Address";
                    l.label = String.valueOf(StructuredPostal.getTypeLabel(getResources(), type, custom));
                } else if (Organization.CONTENT_ITEM_TYPE.equals(mime)) {
                    l.kind = "Work";
                    String job = q.getString(4);
                    l.value = value == null ? job : job == null ? value : job + ", " + value;
                    l.label = "Company";
                } else if (Website.CONTENT_ITEM_TYPE.equals(mime)) {
                    l.kind = "Website";
                    l.label = "Website";
                } else if (Note.CONTENT_ITEM_TYPE.equals(mime)) {
                    l.kind = "Note";
                    l.label = "Note";
                } else if (Event.CONTENT_ITEM_TYPE.equals(mime)) {
                    l.kind = "Date";
                    l.label = type == Event.TYPE_BIRTHDAY ? "Birthday"
                            : type == Event.TYPE_ANNIVERSARY ? "Anniversary" : "Date";
                } else {
                    continue;
                }
                if (l.value == null || l.value.trim().isEmpty()) continue;
                // Copies from several accounts repeat the same values.
                String same = l.kind.equals("Phone") ? l.value.replaceAll("[ ()-]", "") : l.value;
                if (seen.add(l.kind + same)) c.lines.add(l);
            }
        }
        return c;
    }

    private Line first(String kind) {
        for (Line l : shown.lines) if (l.kind.equals(kind)) return l;
        return null;
    }

    private void draw() {
        Contact c = shown;
        page.removeAllViews();
        Avatar a = new Avatar(this, 112);
        a.setName(c.name);
        if (c.photo != null) a.setPhoto(Uri.parse(c.photo));
        LinearLayout.LayoutParams ap = Ui.lp(Ui.WRAP, Ui.WRAP);
        ap.gravity = Gravity.CENTER_HORIZONTAL;
        page.addView(a, ap);
        TextView name = Ui.text(this, c.name, 28, Theme.text);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, Theme.px(10), 0, Theme.px(c.tags == null ? 12 : 4));
        page.addView(name);
        if (c.tags != null) {
            TextView tags = Ui.text(this, c.tags, 15, Theme.dim);
            tags.setGravity(Gravity.CENTER);
            tags.setPadding(0, 0, 0, Theme.px(12));
            page.addView(tags);
        }

        LinearLayout acts = Ui.row(this);
        Line phone = first("Phone"), mail = first("Email");
        View call = null;
        if (phone != null) {
            call = action(acts, "Call", () -> call(this, phone.value));
            action(acts, "Text", () -> send(Intent.ACTION_SENDTO, "smsto", phone.value));
        }
        if (mail != null) action(acts, "Email", () -> send(Intent.ACTION_SENDTO, "mailto", mail.value));
        if (c.editable) action(acts, "Edit", this::edit);
        action(acts, "More", this::openMenu);
        page.addView(acts);

        for (Line l : c.lines) line(l);
        if (c.lines.isEmpty()) page.addView(Ui.hint(this, "No details yet"));
        TextView where = Ui.text(this, "Saved in: " + String.join(", ", c.accounts), 14, Theme.dim);
        where.setPadding(Theme.px(6), Theme.px(12), 0, 0);
        if (!c.accounts.isEmpty()) page.addView(where);
        Kit.group(page);
        if (call != null) call.requestFocus();
    }

    private View action(LinearLayout row, String label, Runnable run) {
        TextView t = Ui.text(this, label, 16, Theme.text);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Theme.shape(Theme.card, Theme.line, 1, 6));
        t.setFocusable(true);
        t.setDefaultFocusHighlightEnabled(false);
        t.setForeground(Ui.selector());
        t.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams p = Ui.lp(0, Theme.px(56), 1f);
        p.setMargins(Theme.px(3), 0, Theme.px(3), 0);
        row.addView(t, p);
        return t;
    }

    private void line(Line l) {
        LinearLayout box = Ui.column(this);
        box.setBackground(Theme.shape(Theme.surface, Theme.line, 1, 6));
        box.setPadding(Theme.px(14), Theme.px(10), Theme.px(12), Theme.px(10));
        box.addView(Ui.text(this, l.value, 19, Theme.text));
        TextView label = Ui.text(this, l.label, 14, Theme.dim);
        label.setPadding(0, Theme.px(5), 0, 0);
        box.addView(label);
        box.setFocusable(true);
        box.setDefaultFocusHighlightEnabled(false);
        box.setForeground(Ui.selector());
        box.setOnClickListener(v -> {
            if (l.kind.equals("Phone")) call(this, l.value);
            else if (l.kind.equals("Email")) send(Intent.ACTION_SENDTO, "mailto", l.value);
            else if (l.kind.equals("Address")) open(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("geo:0,0?q=" + Uri.encode(l.value))));
            else if (l.kind.equals("Website")) open(new Intent(Intent.ACTION_VIEW,
                    Uri.parse(l.value.contains("://") ? l.value : "https://" + l.value)));
            else copy(l.value);
        });
        box.setOnLongClickListener(v -> {
            copy(l.value);
            return true;
        });
        LinearLayout.LayoutParams p = Ui.lp(Ui.MATCH, Ui.WRAP);
        p.topMargin = Theme.px(8);
        page.addView(box, p);
    }

    private void copy(String s) {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("contact", s));
        toast("Copied");
    }

    private void open(Intent i) {
        try {
            startActivity(i);
        } catch (Exception e) {
            toast("No app for this");
        }
    }

    private void send(String action, String scheme, String to) {
        open(new Intent(action, Uri.fromParts(scheme, to, null)));
    }

    private void edit() {
        startActivity(new Intent(this, EditActivity.class).setAction(Intent.ACTION_EDIT).setData(shown.uri()));
    }

    @Override
    void openMenu() {
        Contact c = shown;
        if (c == null) return;
        Map<String, Runnable> m = new LinkedHashMap<>();
        if (c.editable) m.put("Edit", this::edit);
        m.put(c.starred ? "Remove from favorites" : "Add to favorites", () -> {
            ContentValues v = new ContentValues();
            v.put("starred", c.starred ? 0 : 1);
            update(c, v);
        });
        m.put("Share", this::share);
        m.put("Set ringtone", () -> {
            Intent i = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE);
            if (c.ringtone != null) {
                i.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(c.ringtone));
            }
            startActivityForResult(i, ASK_RINGTONE);
        });
        m.put("Delete", () -> Ui.confirm(this, c.google ? "Delete here and from Google?" : "Delete contact?",
                "Delete", () -> io.execute(() -> {
                    getContentResolver().delete(c.uri(), null, null);
                    ui.post(this::finish);
                })));
        Ui.menu(this, c.name, m);
    }

    private void update(Contact c, ContentValues v) {
        io.execute(() -> {
            getContentResolver().update(c.uri(), v, null, null);
            ui.post(this::load);
        });
    }

    private void share() {
        Uri card = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_VCARD_URI, shown.key);
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/x-vcard").putExtra(Intent.EXTRA_STREAM, card)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri(null, card));
        startActivity(Intent.createChooser(i, "Share contact"));
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code != ASK_RINGTONE || result != RESULT_OK || data == null || shown == null) return;
        Uri picked = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
        ContentValues v = new ContentValues();
        v.put("custom_ringtone", picked == null ? null : picked.toString());
        update(shown, v);
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_CALL && shown != null && first("Phone") != null) {
            call(this, first("Phone").value);
            return true;
        }
        return super.onKeyUp(code, e);
    }
}
