package app.qincontacts;

import android.Manifest;
import android.accounts.AccountManager;
import android.content.ContentProviderOperation;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Event;
import android.provider.ContactsContract.CommonDataKinds.GroupMembership;
import android.provider.ContactsContract.CommonDataKinds.Note;
import android.provider.ContactsContract.CommonDataKinds.Organization;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.Photo;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal;
import android.provider.ContactsContract.CommonDataKinds.Website;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.RawContacts;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** New and existing contacts. Only what is changed here is written back. */
public class EditActivity extends Screen {
    private static final int ASK_ACCOUNT = 1, ASK_PHOTO = 2;

    /** One data row: a text box for each column it shows, and perhaps a type to choose. */
    private static final class Row {
        String mime;
        long id = -1;                       // -1 until saved
        final List<String> columns = new ArrayList<>();
        final List<String> loaded = new ArrayList<>();
        final List<EditText> boxes = new ArrayList<>();
        int type, loadedType;
        String customLabel;

        String value(int i) {
            return boxes.get(i).getText().toString().trim();
        }

        boolean empty() {
            for (int i = 0; i < boxes.size(); i++) if (!value(i).isEmpty()) return false;
            return true;
        }

        boolean changed() {
            if (type != loadedType) return true;
            for (int i = 0; i < boxes.size(); i++) if (!value(i).equals(loaded.get(i).trim())) return true;
            return false;
        }
    }

    /** What the database holds for the contact being edited. */
    private static final class Saved {
        final List<ContentValues> data = new ArrayList<>();
        final Map<Long, String> groups = new LinkedHashMap<>();
        Store.Raw raw;
        String account;                     // Google address, or "" for the phone
    }

    private final List<Row> rows = new ArrayList<>();
    private final Map<Long, Long> memberships = new LinkedHashMap<>();   // group -> data row
    private final List<Long> chosenGroups = new ArrayList<>();
    private Map<Long, String> groups = new LinkedHashMap<>();
    private Store.Raw raw;                  // null for a new contact
    private String account = Prefs.PHONE_ONLY;
    private long photoRow = -1;
    private byte[] newPhoto;
    private boolean removePhoto, ready, saving;
    private Uri contactPhoto;
    private Avatar avatar;
    private LinearLayout form, phones, emails;
    private TextView accountButton, labelButton;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Theme.surface);
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        form = Ui.column(this);
        form.setPadding(Theme.px(12), Theme.px(8), Theme.px(12), Theme.px(12));
        scroll.addView(form);
        root.addView(scroll, Ui.lp(Ui.MATCH, 0, 1f));
        setContentView(root);
        if (!Store.canRead(this) || !Store.has(this, Manifest.permission.WRITE_CONTACTS)) {
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS,
                    Manifest.permission.WRITE_CONTACTS}, 1);
        } else {
            begin();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (Store.canRead(this) && Store.has(this, Manifest.permission.WRITE_CONTACTS)) begin();
        else finish();
    }

    private void begin() {
        String action = getIntent().getAction();
        if (Intent.ACTION_INSERT_OR_EDIT.equals(action)) chooseTarget();
        else if (Intent.ACTION_EDIT.equals(action) && getIntent().getData() != null) load(getIntent().getData());
        else load(null);
    }

    /** "Add to contacts" from another app: a new one, or one already here. */
    private void chooseTarget() {
        io.execute(() -> {
            List<Store.Person> all = Store.people(this, "", null);
            ui.post(() -> {
                Map<String, Runnable> m = new LinkedHashMap<>();
                m.put("+ New contact", () -> load(null));
                for (Store.Person p : all) {
                    String name = p.name;
                    while (m.containsKey(name)) name += " ";
                    m.put(name, () -> load(p.uri()));
                }
                Ui.menu(this, "Add to", m);
            });
        });
    }

    private void load(Uri uri) {
        io.execute(() -> {
            Saved s = uri == null ? fresh() : read(uri);
            if (s != null) s.groups.putAll(groupsOf(s.account));
            ui.post(() -> {
                if (s == null) {
                    toast("This contact can't be edited here");
                    finish();
                } else {
                    build(s);
                }
            });
        });
    }

    private Saved fresh() {
        Saved s = new Saved();
        String chosen = Prefs.account(this);
        if (chosen == null) {
            java.util.Set<String> known = Store.googleAccounts(this);
            chosen = known.isEmpty() ? Prefs.PHONE_ONLY : known.iterator().next();
        }
        s.account = chosen;
        return s;
    }

    private Saved read(Uri uri) {
        Saved s = new Saved();
        long contact = -1;
        Uri found = uri.toString().contains("/raw_contacts/")
                ? RawContacts.getContactLookupUri(getContentResolver(), uri)
                : ContactsContract.Contacts.lookupContact(getContentResolver(), uri);
        if (found == null) found = uri;
        try (Cursor q = getContentResolver().query(found, new String[]{"_id"}, null, null, null)) {
            if (q != null && q.moveToFirst()) contact = q.getLong(0);
        }
        s.raw = Store.editable(Store.raws(this, contact));
        if (s.raw == null) return null;
        s.account = s.raw.google() ? s.raw.account : Prefs.PHONE_ONLY;
        try (Cursor q = getContentResolver().query(Data.CONTENT_URI, null, Data.RAW_CONTACT_ID + "=?",
                new String[]{String.valueOf(s.raw.id)}, null)) {
            while (q != null && q.moveToNext()) {
                ContentValues v = new ContentValues();
                v.put("_id", q.getLong(q.getColumnIndexOrThrow("_id")));
                v.put("mimetype", q.getString(q.getColumnIndexOrThrow("mimetype")));
                for (int n = 1; n <= 6; n++) {
                    int col = q.getColumnIndex("data" + n);
                    if (col >= 0 && !q.isNull(col) && q.getType(col) != Cursor.FIELD_TYPE_BLOB) {
                        v.put("data" + n, q.getString(col));
                    }
                }
                s.data.add(v);
            }
        }
        return s;
    }

    private Map<Long, String> groupsOf(String account) {
        Map<Long, String> out = new LinkedHashMap<>();
        if (account.isEmpty()) return out;
        try (Cursor q = getContentResolver().query(ContactsContract.Groups.CONTENT_URI, new String[]{"_id", "title"},
                "account_type=? AND account_name=? AND deleted=0 AND auto_add=0 AND favorites=0",
                new String[]{Store.GOOGLE, account}, "title")) {
            while (q != null && q.moveToNext()) {
                String name = q.getString(1);
                if (name != null && !name.equals("My Contacts") && !name.startsWith("Starred in")) {
                    out.put(q.getLong(0), name);
                }
            }
        }
        return out;
    }

    // ---- The form ----

    private void build(Saved s) {
        raw = s.raw;
        account = s.account;
        groups = s.groups;
        form.removeAllViews();
        rows.clear();

        TextView title = Ui.text(this, raw == null ? "New contact" : "Edit contact", 32, Theme.text);
        title.setPadding(Theme.px(4), Theme.px(4), 0, Theme.px(8));
        form.addView(title);

        accountButton = button("", this::chooseAccount);
        form.addView(accountButton);
        showAccount();

        avatar = new Avatar(this, 88);
        avatar.setName("+");
        avatar.setFocusable(true);
        avatar.setDefaultFocusHighlightEnabled(false);
        avatar.setForeground(Ui.selector());
        avatar.setOnClickListener(v -> photoMenu());
        if (raw != null) {
            Uri u = Uri.withAppendedPath(ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw.id),
                    RawContacts.DisplayPhoto.CONTENT_DIRECTORY);
            contactPhoto = u;
            avatar.setPhoto(u);
        }
        LinearLayout.LayoutParams ap = Ui.lp(Ui.WRAP, Ui.WRAP);
        ap.gravity = Gravity.CENTER_HORIZONTAL;
        ap.setMargins(0, Theme.px(8), 0, Theme.px(2));
        form.addView(avatar, ap);
        for (ContentValues v : s.data) {
            if (Photo.CONTENT_ITEM_TYPE.equals(v.getAsString("mimetype"))) photoRow = v.getAsLong("_id");
            if (GroupMembership.CONTENT_ITEM_TYPE.equals(v.getAsString("mimetype"))) {
                Long group = v.getAsLong("data1");
                if (group != null && groups.containsKey(group)) {
                    memberships.put(group, v.getAsLong("_id"));
                    chosenGroups.add(group);
                }
            }
        }

        Intent in = getIntent();
        section("Name");
        Row name = single(s, StructuredName.CONTENT_ITEM_TYPE, form,
                new String[]{"data2", "data5", "data3"}, new String[]{"First name", "Middle name", "Last name"},
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        // A name stored only as one string goes in the first box.
        for (ContentValues v : s.data) {
            if (name.id != -1 && v.getAsLong("_id") == name.id && name.empty() && v.getAsString("data1") != null) {
                name.boxes.get(0).setText(v.getAsString("data1"));
                name.loaded.set(0, v.getAsString("data1"));
            }
        }
        extra(name, 0, in.getStringExtra(ContactsContract.Intents.Insert.NAME));

        section("Phone");
        phones = many(s, Phone.CONTENT_ITEM_TYPE, "Phone", InputType.TYPE_CLASS_PHONE);
        add(phones, Phone.CONTENT_ITEM_TYPE, "Phone", InputType.TYPE_CLASS_PHONE,
                in.getStringExtra(ContactsContract.Intents.Insert.PHONE));
        form.addView(button("+ Add phone", () -> blank(phones, Phone.CONTENT_ITEM_TYPE, "Phone",
                InputType.TYPE_CLASS_PHONE)));

        section("Email");
        int mailType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;
        emails = many(s, Email.CONTENT_ITEM_TYPE, "Email", mailType);
        add(emails, Email.CONTENT_ITEM_TYPE, "Email", mailType,
                in.getStringExtra(ContactsContract.Intents.Insert.EMAIL));
        form.addView(button("+ Add email", () -> blank(emails, Email.CONTENT_ITEM_TYPE, "Email", mailType)));

        section("More");
        int words = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS;
        int lines = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
        single(s, Organization.CONTENT_ITEM_TYPE, form, new String[]{"data1", "data4"},
                new String[]{"Company", "Job title"}, words);
        single(s, StructuredPostal.CONTENT_ITEM_TYPE, form, new String[]{"data1"}, new String[]{"Address"}, lines);
        birthday(s);
        single(s, Website.CONTENT_ITEM_TYPE, form, new String[]{"data1"}, new String[]{"Website"},
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        Row note = single(s, Note.CONTENT_ITEM_TYPE, form, new String[]{"data1"}, new String[]{"Notes"}, lines);
        extra(note, 0, in.getStringExtra(ContactsContract.Intents.Insert.NOTES));

        labelButton = button("", this::chooseLabels);
        form.addView(labelButton);
        showLabels();

        TextView save = button("Save", this::save);
        save.setTag("solo");
        save.setBackground(Theme.shape(Theme.text, Theme.text, 1, 6));
        save.setTextColor(Theme.onAccent);
        save.setShadowLayer(0, 0, 0, 0);
        save.setGravity(Gravity.CENTER);
        form.addView(save);
        Kit.group(form);
        ready = true;
        name.boxes.get(0).requestFocus();
    }

    private void section(String s) {
        TextView t = Ui.text(this, s, 16, Theme.dim);
        t.setPadding(Theme.px(4), Theme.px(12), 0, Theme.px(2));
        form.addView(t);
    }

    private TextView button(String s, Runnable run) {
        TextView t = Ui.text(this, s, 18, Theme.text);
        t.setBackground(Theme.shape(Theme.card, Theme.line, 1, 6));
        t.setPadding(Theme.px(14), Theme.px(12), Theme.px(14), Theme.px(12));
        t.setFocusable(true);
        t.setDefaultFocusHighlightEnabled(false);
        t.setForeground(Ui.selector());
        t.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams p = Ui.lp(Ui.MATCH, Ui.WRAP);
        p.topMargin = Theme.px(8);
        t.setLayoutParams(p);
        return t;
    }

    private EditText box(String hint, String value, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(inputType);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        e.setText(value);
        e.setTextSize(TypedValue.COMPLEX_UNIT_PX, Theme.textPx(20));
        e.setTypeface(Theme.bold);
        e.setTextColor(Theme.text);
        e.setHintTextColor(Theme.dim);
        e.setPadding(Theme.px(14), Theme.px(10), Theme.px(14), Theme.px(10));
        e.setBackground(Theme.shape(Theme.surface, Theme.line, 1, 6));
        e.setOnFocusChangeListener((v, on) -> v.setBackground(on
                ? Theme.shape(Theme.cardHi, Theme.text, 2, 6) : Theme.shape(Theme.surface, Theme.line, 1, 6)));
        return e;
    }

    private Row row(String mime, ContentValues v, LinearLayout into, String[] columns, String[] hints,
                    int inputType) {
        Row r = new Row();
        r.mime = mime;
        if (v != null) r.id = v.getAsLong("_id");
        for (int i = 0; i < columns.length; i++) {
            String value = v == null || v.getAsString(columns[i]) == null ? "" : v.getAsString(columns[i]);
            r.columns.add(columns[i]);
            r.loaded.add(value);
            EditText e = box(hints[i], value, inputType);
            r.boxes.add(e);
            LinearLayout.LayoutParams p = Ui.lp(Ui.MATCH, Ui.WRAP);
            p.topMargin = Theme.px(6);
            into.addView(e, p);
        }
        rows.add(r);
        return r;
    }

    /** A kind shown once: the first saved row of it, or an empty one. */
    private Row single(Saved s, String mime, LinearLayout into, String[] columns, String[] hints, int inputType) {
        for (ContentValues v : s.data) {
            if (mime.equals(v.getAsString("mimetype"))) return row(mime, v, into, columns, hints, inputType);
        }
        return row(mime, null, into, columns, hints, inputType);
    }

    private void birthday(Saved s) {
        ContentValues mine = null;
        for (ContentValues v : s.data) {
            if (Event.CONTENT_ITEM_TYPE.equals(v.getAsString("mimetype"))
                    && String.valueOf(Event.TYPE_BIRTHDAY).equals(v.getAsString("data2"))) {
                mine = v;
                break;
            }
        }
        Row r = row(Event.CONTENT_ITEM_TYPE, mine, form, new String[]{"data1"},
                new String[]{"Birthday (YYYY-MM-DD)"}, InputType.TYPE_CLASS_DATETIME);
        r.type = r.loadedType = Event.TYPE_BIRTHDAY;
    }

    /** Every saved phone or email, each with its type, and an empty one if there are none. */
    private LinearLayout many(Saved s, String mime, String hint, int inputType) {
        LinearLayout into = Ui.column(this);
        form.addView(into);
        for (ContentValues v : s.data) {
            if (mime.equals(v.getAsString("mimetype"))) typed(into, mime, v, hint, inputType);
        }
        return into;
    }

    /** Puts a value handed over by another app into a new box. */
    private void add(LinearLayout into, String mime, String hint, int inputType, String value) {
        if (value != null && !value.isEmpty()) {
            typed(into, mime, null, hint, inputType).boxes.get(0).setText(value);
        } else if (into.getChildCount() == 0) {
            typed(into, mime, null, hint, inputType);
        }
    }

    private void blank(LinearLayout into, String mime, String hint, int inputType) {
        Row added = typed(into, mime, null, hint, inputType);
        Kit.group(form);
        added.boxes.get(0).requestFocus();
    }

    private Row typed(LinearLayout into, String mime, ContentValues v, String hint, int inputType) {
        Row r = row(mime, v, into, new String[]{"data1"}, new String[]{hint}, inputType);
        boolean phone = mime.equals(Phone.CONTENT_ITEM_TYPE);
        Integer saved = v == null ? null : v.getAsInteger("data2");
        r.type = r.loadedType = saved != null ? saved : phone ? Phone.TYPE_MOBILE : Email.TYPE_HOME;
        r.customLabel = v == null ? null : v.getAsString("data3");
        TextView type = button("", () -> {});
        type.setTextColor(Theme.dim);
        type.setPadding(Theme.px(14), Theme.px(6), Theme.px(14), Theme.px(6));
        type.setTextSize(TypedValue.COMPLEX_UNIT_PX, Theme.textPx(15));
        Runnable show = () -> type.setText("Type: " + typeName(phone, r.type, r.customLabel));
        show.run();
        type.setOnClickListener(x -> {
            int[] types = phone
                    ? new int[]{Phone.TYPE_MOBILE, Phone.TYPE_HOME, Phone.TYPE_WORK, Phone.TYPE_OTHER}
                    : new int[]{Email.TYPE_HOME, Email.TYPE_WORK, Email.TYPE_OTHER};
            Map<String, Runnable> m = new LinkedHashMap<>();
            for (int t : types) m.put(typeName(phone, t, null), () -> {
                r.type = t;
                show.run();
            });
            Ui.menu(this, "Type", m);
        });
        ((LinearLayout.LayoutParams) type.getLayoutParams()).topMargin = Theme.px(2);
        into.addView(type);
        return r;
    }

    private String typeName(boolean phone, int type, String custom) {
        return String.valueOf(phone ? Phone.getTypeLabel(getResources(), type, custom)
                : Email.getTypeLabel(getResources(), type, custom));
    }

    private void extra(Row r, int i, String value) {
        if (value != null && !value.isEmpty() && r.value(i).isEmpty()) r.boxes.get(i).setText(value);
    }

    // ---- Account, labels, photo ----

    private void showAccount() {
        accountButton.setText("Save to: " + (account.isEmpty() ? "This phone only" : account));
    }

    private void chooseAccount() {
        if (raw != null) {
            toast(account.isEmpty() ? "Move it from Organize > Move phone contacts" : "Already in this account");
            return;
        }
        io.execute(() -> {
            java.util.Set<String> known = Store.googleAccounts(this);
            ui.post(() -> {
                Map<String, Runnable> m = new LinkedHashMap<>();
                for (String a : known) m.put(a, () -> useAccount(a));
                m.put("Another Google account", () -> startActivityForResult(AccountManager.newChooseAccountIntent(
                        null, null, new String[]{Store.GOOGLE}, null, null, null, null), ASK_ACCOUNT));
                m.put("This phone only", () -> useAccount(Prefs.PHONE_ONLY));
                Ui.menu(this, "Save to", m);
            });
        });
    }

    private void useAccount(String name) {
        account = name;
        Prefs.setAccount(this, name);
        chosenGroups.clear();
        showAccount();
        io.execute(() -> {
            Map<Long, String> found = groupsOf(name);
            ui.post(() -> {
                groups = found;
                showLabels();
            });
        });
    }

    private void showLabels() {
        List<String> names = new ArrayList<>();
        for (long g : chosenGroups) names.add(groups.get(g));
        labelButton.setText("Labels: " + (names.isEmpty() ? "none" : String.join(", ", names)));
        labelButton.setVisibility(groups.isEmpty() ? View.GONE : View.VISIBLE);
        if (ready) Kit.group(form);
    }

    private void chooseLabels() {
        Map<String, Runnable> m = new LinkedHashMap<>();
        for (Map.Entry<Long, String> g : groups.entrySet()) {
            long id = g.getKey();
            String name = (chosenGroups.contains(id) ? "\u2713  " : "      ") + g.getValue();
            while (m.containsKey(name)) name += " ";
            m.put(name, () -> {
                if (!chosenGroups.remove(id)) chosenGroups.add(id);
                showLabels();
            });
        }
        Ui.menu(this, "Labels", m);
    }

    private void photoMenu() {
        Map<String, Runnable> m = new LinkedHashMap<>();
        m.put("Choose picture", () -> {
            try {
                startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), ASK_PHOTO);
            } catch (Exception e) {
                toast("No app to pick pictures");
            }
        });
        if (photoRow != -1 || newPhoto != null) m.put("Remove picture", () -> {
            newPhoto = null;
            removePhoto = true;
            contactPhoto = null;
            avatar.setPhoto(null);
        });
        Ui.menu(this, "Picture", m);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        if (code == ASK_ACCOUNT) {
            String name = data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
            if (name != null) useAccount(name);
        } else if (code == ASK_PHOTO && data.getData() != null) {
            try {
                Bitmap b = ImageDecoder.decodeBitmap(
                        ImageDecoder.createSource(getContentResolver(), data.getData()), (d, info, src) -> {
                            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                            float scale = Math.min(1f, 720f / Math.max(w, h));
                            d.setTargetSize(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)));
                        });
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.JPEG, 90, out);
                newPhoto = out.toByteArray();
                removePhoto = false;
                avatar.setPhoto(data.getData());
            } catch (Exception e) {
                toast("Couldn't read that picture");
            }
        }
    }

    // ---- Saving ----

    private boolean changed() {
        if (!ready) return false;
        for (Row r : rows) if (r.id == -1 ? !r.empty() : r.changed()) return true;
        List<Long> before = new ArrayList<>(memberships.keySet());
        return newPhoto != null || (removePhoto && photoRow != -1)
                || !(before.size() == chosenGroups.size() && before.containsAll(chosenGroups));
    }

    private void save() {
        if (saving) return;
        if (!changed()) {
            if (raw == null) toast("Nothing to save");
            else finish();
            return;
        }
        saving = true;
        ArrayList<ContentProviderOperation> ops = new ArrayList<>();
        if (raw == null) {
            boolean phone = account.isEmpty();
            ops.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                    .withValue(RawContacts.ACCOUNT_TYPE, phone ? null : Store.GOOGLE)
                    .withValue(RawContacts.ACCOUNT_NAME, phone ? null : account).build());
        }
        for (Row r : rows) {
            Uri at = r.id == -1 ? null : ContentUris.withAppendedId(Data.CONTENT_URI, r.id);
            if (at == null ? r.empty() : !r.changed()) continue;
            if (r.empty()) {            // saved before, cleared now
                ops.add(ContentProviderOperation.newDelete(at).build());
                continue;
            }
            ContentValues v = new ContentValues();
            for (int i = 0; i < r.columns.size(); i++) {
                String value = r.value(i);
                v.put(r.columns.get(i), value.isEmpty() ? null : value);
            }
            if (r.mime.equals(Phone.CONTENT_ITEM_TYPE) || r.mime.equals(Email.CONTENT_ITEM_TYPE)
                    || r.mime.equals(Event.CONTENT_ITEM_TYPE)) {
                v.put("data2", r.type);
            }
            if (r.mime.equals(StructuredPostal.CONTENT_ITEM_TYPE)) {
                // The old street, city and so on no longer match the edited text.
                for (int n = 4; n <= 10; n++) v.putNull("data" + n);
            }
            if (at == null) ops.add(insert(r.mime).withValues(v).build());
            else ops.add(ContentProviderOperation.newUpdate(at).withValues(v).build());
        }
        if (photoRow != -1 && (removePhoto || newPhoto != null)) {
            ops.add(ContentProviderOperation.newDelete(
                    ContentUris.withAppendedId(Data.CONTENT_URI, photoRow)).build());
        }
        if (newPhoto != null) {
            ops.add(insert(Photo.CONTENT_ITEM_TYPE).withValue(Photo.PHOTO, newPhoto)
                    .withValue(Data.IS_SUPER_PRIMARY, 1).build());
        }
        for (Map.Entry<Long, Long> m : memberships.entrySet()) {
            if (!chosenGroups.contains(m.getKey())) {
                ops.add(ContentProviderOperation.newDelete(
                        ContentUris.withAppendedId(Data.CONTENT_URI, m.getValue())).build());
            }
        }
        for (long g : chosenGroups) {
            if (!memberships.containsKey(g)) ops.add(target(Store.membership(g)).build());
        }
        boolean isNew = raw == null;
        String to = account;
        io.execute(() -> {
            try {
                if (isNew && !to.isEmpty()) {
                    long group = Store.defaultGroup(this, to);
                    if (group >= 0) ops.add(target(Store.membership(group)).build());
                }
                android.content.ContentProviderResult[] done =
                        getContentResolver().applyBatch(ContactsContract.AUTHORITY, ops);
                Uri made = isNew ? RawContacts.getContactLookupUri(getContentResolver(), done[0].uri) : null;
                ui.post(() -> {
                    toast("Saved");
                    if (made != null && getCallingActivity() != null) {
                        setResult(RESULT_OK, new Intent().setData(made));
                    } else if (made != null) {
                        startActivity(new Intent(this, DetailActivity.class).setData(made));
                    }
                    finish();
                });
            } catch (Exception e) {
                ui.post(() -> {
                    saving = false;
                    toast("Couldn't save");
                });
            }
        });
    }

    private ContentProviderOperation.Builder target(ContentProviderOperation.Builder b) {
        return raw == null ? b.withValueBackReference(Data.RAW_CONTACT_ID, 0)
                : b.withValue(Data.RAW_CONTACT_ID, raw.id);
    }

    private ContentProviderOperation.Builder insert(String mime) {
        return target(ContentProviderOperation.newInsert(Data.CONTENT_URI).withValue(Data.MIMETYPE, mime));
    }

    @Override
    void openMenu() {
        if (!ready) return;
        Map<String, Runnable> m = new LinkedHashMap<>();
        m.put("Save", this::save);
        m.put("Discard", this::finish);
        Ui.menu(this, "Contact", m);
    }

    @Override
    public void onBackPressed() {
        if (!changed()) {
            super.onBackPressed();
            return;
        }
        Map<String, Runnable> m = new LinkedHashMap<>();
        m.put("Save", this::save);
        m.put("Discard", this::finish);
        m.put("Keep editing", () -> {});
        Ui.menu(this, "Unsaved changes", m);
    }
}
