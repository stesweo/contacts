package app.qincontacts;

import android.Manifest;
import android.accounts.AccountManager;
import android.app.Dialog;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The contact list, Highlights and Organize, and the picker other apps open. */
public class MainActivity extends Screen {
    private static final int CONTACTS = 0, HIGHLIGHTS = 1, ORGANIZE = 2, LABELS = 3, LABEL = 4;
    private static final int ASK_ACCOUNT = 2, ASK_EXPORT = 3;

    /** One row of whichever page is open. */
    private static final class Item {
        String avatar, photo, title, sub, right, number;
        boolean header, strong, hero;
        Store.Person who;
        Runnable action, menu;
    }

    private final List<Item> items = new ArrayList<>();
    private volatile java.util.Map<Long, String> tags = new java.util.HashMap<>();
    private final Runnable reload = this::reload;
    private final ContentObserver observer = new ContentObserver(ui) {
        @Override
        public void onChange(boolean self) {
            ui.removeCallbacks(reload);
            ui.postDelayed(reload, 400);
        }
    };
    private int page = CONTACTS, generation;
    private long label;
    private String labelName;
    private boolean picking, pickingNumber, busy;
    private LinearLayout search;
    private TextView title, hint;
    private NavBar nav;
    private final java.util.Map<Long, android.graphics.Bitmap> photos = new java.util.HashMap<>();
    private View more;
    private EditText field;
    private ListView list;

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return items.get(i).action != null; }
        @Override public View getView(int i, View old, ViewGroup parent) { return row(i); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String action = getIntent().getAction();
        picking = Intent.ACTION_PICK.equals(action) || Intent.ACTION_GET_CONTENT.equals(action);
        if (picking) {
            String type = getIntent().resolveType(this);
            pickingNumber = type != null && type.contains("phone");
        }

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Theme.surface);
        title = Ui.text(this, "", 32, Theme.text);
        title.setPadding(Theme.px(16), Theme.px(14), Theme.px(16), Theme.px(8));
        root.addView(title);

        search = Ui.row(this);
        LinearLayout box = Ui.row(this);
        box.setBackground(Theme.shape(Theme.surface, Theme.line, 1, 6));
        box.setPadding(Theme.px(14), 0, Theme.px(8), 0);
        ImageView glass = new ImageView(this);
        glass.setImageResource(R.drawable.ic_search);
        glass.setImageTintList(ColorStateList.valueOf(Theme.dim));
        box.addView(glass, Ui.lp(Theme.px(26), Theme.px(26)));
        field = new EditText(this);
        field.setBackground(null);
        field.setSingleLine(true);
        field.setPadding(Theme.px(10), 0, 0, 0);
        field.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN
                | EditorInfo.IME_ACTION_DONE);
        field.setTextSize(TypedValue.COMPLEX_UNIT_PX, Theme.textPx(20));
        field.setTypeface(Theme.regular);
        field.setTextColor(Theme.text);
        field.setHintTextColor(Theme.dim);
        field.setHint("Search");
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                reload();
            }
        });
        box.addView(field, Ui.lp(0, Ui.WRAP, 1f));
        search.addView(box, Ui.lp(0, Theme.px(46), 1f));
        more = Ui.button(this, R.drawable.ic_more, "Options", this::options);
        search.addView(more, Ui.lp(Theme.px(50), Theme.px(50)));
        LinearLayout.LayoutParams sp = Ui.lp(Ui.MATCH, Ui.WRAP);
        sp.setMargins(Theme.px(16), Theme.px(12), Theme.px(3), Theme.px(8));
        root.addView(search, sp);

        list = Ui.list(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> {
            if (items.get(i).action != null) items.get(i).action.run();
        });
        list.setOnItemLongClickListener((p, v, i, id) -> {
            if (items.get(i).menu == null) return false;
            items.get(i).menu.run();
            return true;
        });
        root.addView(list, Ui.lp(Ui.MATCH, 0, 1f));
        hint = Ui.hint(this, "");
        root.addView(hint);
        nav = new NavBar(this, new int[]{R.drawable.nav_person, R.drawable.nav_star, R.drawable.nav_folder},
                new String[]{"Contacts", "Highlights", "Organize"}, Theme.bold, this::show);
        if (!picking) root.addView(nav);
        list.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int i, long id) {
                // The large card is ringed; rows are washed grey.
                list.setSelector(i < items.size() && items.get(i).hero
                        ? new android.graphics.drawable.GradientDrawable() {{
                            setStroke(Theme.px(5), 0xFF8E8E93);
                            setCornerRadius(Theme.px(24));
                        }} : Theme.shape(0, Theme.text, 2.5f, 6));
            }

            @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });
        setContentView(root);

        show(CONTACTS);
        requestPermissions(new String[]{Manifest.permission.READ_CONTACTS,
                Manifest.permission.WRITE_CONTACTS, Manifest.permission.CALL_PHONE}, 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        watch();
        reload();
    }

    private void watch() {
        getContentResolver().unregisterContentObserver(observer);
        if (Store.canRead(this)) {
            getContentResolver().registerContentObserver(ContactsContract.AUTHORITY_URI, true, observer);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        watch();
        reload();
        list.requestFocus();
    }

    @Override
    protected void onPause() {
        super.onPause();
        getContentResolver().unregisterContentObserver(observer);
    }

    private void show(int to) {
        page = to;
        title.setText(to == LABELS ? "Labels" : to == LABEL ? labelName : picking ? "Choose a contact" : "");
        title.setVisibility(to == LABELS || to == LABEL || picking ? View.VISIBLE : View.GONE);
        search.setVisibility(to == CONTACTS ? View.VISIBLE : View.GONE);
        int current = to >= LABELS ? ORGANIZE : to;
        nav.select(current);
        hint.setText(to == CONTACTS ? "OK:open  CALL:call  hold#:menu" : "OK:select  BACK:close");
        field.setText("");
        items.clear();
        adapter.notifyDataSetChanged();
        reload();
        list.requestFocus();
    }

    private void reload() {
        int mine = ++generation;
        int where = page;
        String query = field.getText().toString().trim();
        hint.setVisibility(Prefs.on(this, Prefs.HIDE_HINT) ? View.GONE : View.VISIBLE);
        io.execute(() -> {
            if (Store.canRead(this)) tags = Store.labels(this);
            ui.post(photos::clear);
            List<Item> out = where == CONTACTS ? contacts(query) : where == HIGHLIGHTS ? highlights()
                    : where == ORGANIZE ? organize() : where == LABELS ? labels() : members();
            ui.post(() -> {
                if (mine != generation) return;
                items.clear();
                items.addAll(out);
                adapter.notifyDataSetChanged();
                if (getCurrentFocus() == null) list.requestFocus();
            });
        });
    }

    private static Item item(String title, String sub, Runnable action) {
        Item i = new Item();
        i.title = title;
        i.sub = sub;
        i.action = action;
        return i;
    }

    private static Item header(String title) {
        Item i = item(title, null, null);
        i.header = true;
        return i;
    }

    private Item person(Store.Person p) {
        Item i = item(p.name, tags.get(p.id), () -> open(p));
        i.who = p;
        i.avatar = p.name;
        i.photo = p.photo;
        if (p.starred) i.right = "*";
        i.menu = () -> personMenu(p);
        return i;
    }

    private List<Item> contacts(String query) {
        List<Item> out = new ArrayList<>();
        if (!Store.canRead(this)) {
            out.add(item("Allow contacts", "Needed to show them", () -> requestPermissions(new String[]{
                    Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS}, 1)));
            return out;
        }
        if (pickingNumber) {
            for (Store.Person p : Store.numbers(this, query)) {
                Item i = item(p.name, p.label + "  " + p.number, () -> answer(
                        ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, p.id)));
                i.avatar = p.name;
                i.photo = p.photo;
                out.add(i);
            }
            if (out.isEmpty()) out.add(header("No match"));
            return out;
        }
        List<Store.Person> all = Store.people(this, query, null);
        Store.Person top = null;
        if (!picking && query.isEmpty() && !all.isEmpty()) {
            top = all.get(0);
            for (Store.Person p : all) {
                if (p.starred) {
                    top = p;
                    break;
                }
            }
            Item big = person(top);
            big.hero = true;
            out.add(big);
        }
        if (!picking && query.isEmpty()) out.add(item("+ Create contact", null, this::create));
        if (query.isEmpty()) {
            boolean first = true;
            for (Store.Person p : all) {
                if (!p.starred || p == top) continue;
                if (first) out.add(header("Favorites"));
                first = false;
                out.add(person(p));
            }
        }
        String letter = null;
        for (Store.Person p : all) {
            if (p == top) continue;
            String now = Avatar.letterFor(p.name);
            if (query.isEmpty() && !now.equals(letter)) out.add(header(letter = now));
            out.add(person(p));
        }
        if (all.isEmpty()) out.add(header(query.isEmpty() ? "No contacts yet" : "No match"));
        return out;
    }

    private List<Item> highlights() {
        List<Item> out = new ArrayList<>();
        out.add(header("Favorites"));
        List<Store.Person> starred = Store.people(this, "", "starred=1");
        for (Store.Person p : starred) out.add(person(p));
        if (starred.isEmpty()) out.add(item("None yet", "Open a contact and add it", () -> show(CONTACTS)));
        out.add(header("Recently changed"));
        List<Store.Person> recent = new ArrayList<>();
        if (Store.canRead(this)) {
            try (Cursor q = getContentResolver().query(ContactsContract.Contacts.CONTENT_URI,
                    new String[]{"_id", "lookup", "display_name", "photo_thumb_uri", "starred"}, null, null,
                    "contact_last_updated_timestamp DESC")) {
                while (q != null && recent.size() < 10 && q.moveToNext()) {
                    Store.Person p = new Store.Person();
                    p.id = q.getLong(0);
                    p.key = q.getString(1);
                    p.name = q.getString(2) == null ? "(No name)" : q.getString(2);
                    p.photo = q.getString(3);
                    p.starred = q.getInt(4) != 0;
                    recent.add(p);
                }
            }
        }
        for (Store.Person p : recent) out.add(person(p));
        return out;
    }

    private List<Item> organize() {
        List<Item> out = new ArrayList<>();
        out.add(header("Google account"));
        String account = Prefs.account(this);
        boolean google = account != null && !account.isEmpty();
        out.add(item("Save new contacts to", account == null ? "Not chosen. OK to choose"
                : google ? account : "This phone only", this::chooseAccount));
        if (google) {
            boolean on = Store.has(this, Manifest.permission.READ_SYNC_SETTINGS) && Store.syncOn(account);
            Item sync = item("Contacts sync", on ? "OK to open account settings"
                    : "Off. OK to turn it on", () -> startActivity(new Intent(Settings.ACTION_SYNC_SETTINGS)));
            sync.right = on ? "[ON]" : "[OFF]";
            sync.strong = !on;
            out.add(sync);
            int waiting = Store.waiting(this, account);
            out.add(item("Sync now", waiting == 0 ? "Nothing waiting to upload"
                    : waiting + " waiting to upload", () -> {
                Store.syncNow(account);
                toast("Sync requested");
            }));
            int local = Store.phoneOnly(this);
            if (local > 0) {
                out.add(item("Move phone contacts", local + " only on this phone", () -> Ui.confirm(this,
                        "Move " + local + " to Google?", "Move", () -> move(account))));
            }
        }
        out.add(header("Organize"));
        out.add(item("Labels", "Groups of contacts", () -> show(LABELS)));
        out.add(item("Export to file", "All contacts as .vcf", this::export));
        out.add(header("Settings"));
        Item hints = item("Hide key hints", null, () -> {
            Prefs.toggle(this, Prefs.HIDE_HINT);
            reload();
        });
        hints.right = Prefs.on(this, Prefs.HIDE_HINT) ? "[ON]" : "[OFF]";
        out.add(hints);
        return out;
    }

    private List<Item> labels() {
        List<Item> out = new ArrayList<>();
        String account = Prefs.account(this);
        if (account != null && !account.isEmpty()) {
            Item add = item("+ New label", null, () -> newLabel(account));
            add.strong = true;
            out.add(add);
        }
        if (Store.canRead(this)) {
            try (Cursor q = getContentResolver().query(ContactsContract.Groups.CONTENT_URI,
                    new String[]{"_id", "title", "account_name"}, "deleted=0 AND auto_add=0 AND favorites=0",
                    null, "title")) {
                while (q != null && q.moveToNext()) {
                    long id = q.getLong(0);
                    String name = q.getString(1);
                    if (name == null || name.equals("My Contacts") || name.startsWith("Starred in")) continue;
                    out.add(item(name, q.getString(2), () -> {
                        label = id;
                        labelName = name;
                        show(LABEL);
                    }));
                }
            }
        }
        if (out.isEmpty()) out.add(header("No labels"));
        return out;
    }

    private List<Item> members() {
        List<Item> out = new ArrayList<>();
        StringBuilder ids = new StringBuilder();
        try (Cursor q = getContentResolver().query(ContactsContract.Data.CONTENT_URI, new String[]{"contact_id"},
                "mimetype=? AND data1=?", new String[]{ContactsContract.CommonDataKinds.GroupMembership
                        .CONTENT_ITEM_TYPE, String.valueOf(label)}, null)) {
            while (q != null && q.moveToNext()) ids.append(ids.length() > 0 ? "," : "").append(q.getLong(0));
        }
        if (ids.length() > 0) {
            for (Store.Person p : Store.people(this, "", "_id IN (" + ids + ")")) out.add(person(p));
        }
        if (out.isEmpty()) out.add(header("No one yet. Add from Edit"));
        return out;
    }

    private void newLabel(String account) {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = Ui.column(this);
        box.setBackground(Theme.shape(Theme.card, Theme.line, 1, 7));
        box.setPadding(Theme.px(16), Theme.px(14), Theme.px(16), Theme.px(14));
        box.addView(Ui.text(this, "New label", 18, Theme.dim));
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setTypeface(Theme.bold);
        name.setTextColor(Theme.text);
        name.setHintTextColor(Theme.dim);
        name.setHint("Name");
        name.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_DONE);
        box.addView(name);
        TextView create = Ui.text(this, "Create", 20, Theme.text);
        create.setGravity(Gravity.CENTER);
        create.setPadding(0, Theme.px(12), 0, Theme.px(12));
        create.setBackground(Theme.shape(Theme.card, Theme.line, 1, 6));
        create.setFocusable(true);
        create.setDefaultFocusHighlightEnabled(false);
        create.setForeground(Ui.selector());
        create.setOnClickListener(v -> {
            String s = name.getText().toString().trim();
            if (s.isEmpty()) return;
            d.dismiss();
            io.execute(() -> {
                ContentValues values = new ContentValues();
                values.put("title", s);
                values.put("account_type", Store.GOOGLE);
                values.put("account_name", account);
                values.put("group_visible", 1);
                getContentResolver().insert(ContactsContract.Groups.CONTENT_URI, values);
                ui.post(this::reload);
            });
        });
        box.addView(create);
        d.setContentView(box);
        d.getWindow().setBackgroundDrawable(new ColorDrawable(0));
        d.getWindow().setLayout(Theme.px(440), Ui.WRAP);
        d.show();
    }

    private void chooseAccount() {
        io.execute(() -> {
            java.util.Set<String> known = Store.googleAccounts(this);
            ui.post(() -> {
                Map<String, Runnable> m = new LinkedHashMap<>();
                for (String a : known) m.put(a, () -> useAccount(a));
                m.put("Another Google account", () -> startActivityForResult(AccountManager.newChooseAccountIntent(
                        null, null, new String[]{Store.GOOGLE}, null, null, null, null), ASK_ACCOUNT));
                m.put("This phone only", () -> useAccount(Prefs.PHONE_ONLY));
                Ui.menu(this, "Save new contacts to", m);
            });
        });
    }

    private void useAccount(String name) {
        Prefs.setAccount(this, name);
        reload();
    }

    private void move(String account) {
        if (busy) return;
        busy = true;
        toast("Moving...");
        io.execute(() -> {
            int[] r = Store.moveToGoogle(this, account);
            Store.syncNow(account);
            ui.post(() -> {
                busy = false;
                toast("Moved " + r[0] + (r[1] > 0 ? ", " + r[1] + " could not be moved" : ""));
                reload();
            });
        });
    }

    private void export() {
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/x-vcard").putExtra(Intent.EXTRA_TITLE, "contacts.vcf"), ASK_EXPORT);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        if (code == ASK_ACCOUNT) {
            String name = data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
            if (name != null) useAccount(name);
        } else if (code == ASK_EXPORT && data.getData() != null) {
            Uri to = data.getData();
            io.execute(() -> {
                String said;
                try {
                    said = "Exported " + Store.export(this, to);
                } catch (Exception e) {
                    said = "Export failed";
                }
                String s = said;
                ui.post(() -> toast(s));
            });
        }
    }

    private android.graphics.Bitmap photo(Store.Person p) {
        if (p.photo == null) return null;
        if (!photos.containsKey(p.id)) {
            android.graphics.Bitmap b = null;
            try (java.io.InputStream in = ContactsContract.Contacts.openContactPhotoInputStream(
                    getContentResolver(), ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, p.id), true)) {
                if (in != null) b = android.graphics.BitmapFactory.decodeStream(in);
            } catch (Exception ignored) {
            }
            photos.put(p.id, b);
        }
        return photos.get(p.id);
    }

    private View row(int at) {
        Item i = items.get(at);
        if (i.header) {
            TextView t = Ui.text(this, i.title, 17, Theme.dim);
            t.setPadding(Theme.px(14), Theme.px(14), Theme.px(8), Theme.px(8));
            return t;
        }
        if (i.hero) {
            LinearLayout wrap = Ui.column(this);
            wrap.setPadding(0, 0, 0, Theme.px(12));
            wrap.addView(new Hero(this, i.title, null, photo(i.who)).labels(i.sub));
            return wrap;
        }
        LinearLayout r = Ui.row(this);
        boolean first = at == 0 || items.get(at - 1).header || items.get(at - 1).hero;
        boolean last = at == items.size() - 1 || items.get(at + 1).header;
        r.setBackground(new Group(first, last, Theme.card, Theme.px(18), Theme.px(i.avatar != null ? 70 : 16)));
        r.setMinimumHeight(Theme.px(i.avatar != null ? 68 : 58));
        r.setPadding(Theme.px(14), Theme.px(8), Theme.px(14), Theme.px(8));
        if (i.avatar != null) {
            Avatar a = new Avatar(this, 44);
            a.setName(i.avatar);
            if (i.photo != null) a.setPhoto(Uri.parse(i.photo));
            LinearLayout.LayoutParams ap = Ui.lp(Ui.WRAP, Ui.WRAP);
            ap.rightMargin = Theme.px(12);
            r.addView(a, ap);
        }
        LinearLayout col = Ui.column(this);
        TextView name = Ui.text(this, i.title, 21, Theme.text);
        Ui.oneLine(name);
        col.addView(name);
        if (i.sub != null) {
            TextView sub = Ui.text(this, i.sub, i.who != null ? 14 : 15, Theme.dim);
            sub.setTypeface(Theme.regular);
            Ui.oneLine(sub);
            sub.setPadding(0, Theme.px(6), 0, 0);
            col.addView(sub);
        }
        r.addView(col, Ui.lp(0, Ui.WRAP, 1f));
        if (i.right != null && i.right.startsWith("[")) {
            r.addView(Kit.toggle(this, i.right.equals("[ON]")));
        } else if (i.right != null) {
            TextView right = Ui.text(this, i.right.equals("*") ? "\u2605" : i.right, 17, Theme.dim);
            right.setPadding(Theme.px(8), 0, 0, 0);
            r.addView(right);
        }
        return r;
    }

    private void answer(Uri uri) {
        ui.post(() -> {
            setResult(RESULT_OK, new Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            finish();
        });
    }

    private void open(Store.Person p) {
        if (picking) answer(p.uri());
        else startActivity(new Intent(this, DetailActivity.class).setData(p.uri()));
    }

    private void create() {
        startActivity(new Intent(this, EditActivity.class).setAction(Intent.ACTION_INSERT));
    }

    private void options() {
        Map<String, Runnable> m = new LinkedHashMap<>();
        m.put("Create contact", this::create);
        m.put("Highlights", () -> show(HIGHLIGHTS));
        m.put("Organize", () -> show(ORGANIZE));
        Ui.menu(this, "Contacts", m);
    }

    private void personMenu(Store.Person p) {
        if (picking) return;
        Map<String, Runnable> m = new LinkedHashMap<>();
        m.put("Open", () -> open(p));
        m.put("Call", () -> call(p));
        m.put("Edit", () -> startActivity(new Intent(this, EditActivity.class)
                .setAction(Intent.ACTION_EDIT).setData(p.uri())));
        m.put("Create contact", this::create);
        Ui.menu(this, p.name, m);
    }

    private void call(Store.Person p) {
        io.execute(() -> {
            String number = null;
            try (Cursor q = getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{"data1"}, "contact_id=?", new String[]{String.valueOf(p.id)},
                    "is_super_primary DESC, is_primary DESC")) {
                if (q != null && q.moveToFirst()) number = q.getString(0);
            }
            String n = number;
            ui.post(() -> {
                if (n == null) toast("No number");
                else DetailActivity.call(this, n);
            });
        });
    }

    private Item selected() {
        int i = list.hasFocus() ? list.getSelectedItemPosition() : -1;
        return i >= 0 && i < items.size() ? items.get(i) : null;
    }

    @Override
    void openMenu() {
        Item i = selected();
        if (i != null && i.menu != null && !picking) i.menu.run();
        else if (!picking) options();
    }

    /** Left and Right step through the three tabs. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean left = k == KeyEvent.KEYCODE_DPAD_LEFT, right = k == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (picking || !(left || right)) return super.dispatchKeyEvent(e);
        // While there is typed text, the arrows move the cursor, and Right goes on to the three dots.
        if (field.hasFocus() && field.length() > 0
                && (left || field.getSelectionEnd() < field.length())) return super.dispatchKeyEvent(e);
        if (e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() > 0) return true;
        if (field.hasFocus() && right) more.requestFocus();
        else if (more.hasFocus() && left) field.requestFocus();
        else show(((page >= LABELS ? ORGANIZE : page) + (right ? 1 : 2)) % 3);
        return true;
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        Item i = selected();
        if (code == KeyEvent.KEYCODE_CALL && i != null && i.who != null && !picking) {
            call(i.who);
            return true;
        }
        return super.onKeyUp(code, e);
    }

    @Override
    public void onBackPressed() {
        if (page == LABEL) show(LABELS);
        else if (page == LABELS) show(ORGANIZE);
        else if (page != CONTACTS) show(CONTACTS);
        else if (field.getText().length() > 0) {
            field.setText("");
            list.requestFocus();
        } else {
            super.onBackPressed();
        }
    }
}
