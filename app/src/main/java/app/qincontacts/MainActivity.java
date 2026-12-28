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
        boolean header, strong;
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
    private LinearLayout search, tabs;
    private TextView title, hint;
    private final ImageView[] tabIcons = new ImageView[3];
    private final TextView[] tabNames = new TextView[3];
    private View more;
    private EditText field;
    private ListView list;

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return items.get(i).action != null; }
        @Override public View getView(int i, View old, ViewGroup parent) { return row(items.get(i)); }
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
        tabs = Ui.row(this);
        tabs.setPadding(Theme.px(10), Theme.px(8), Theme.px(10), 0);
        String[] names = {"Contacts", "Highlights", "Organize"};
        for (int i = 0; i < 3; i++) {
            int which = i;
            LinearLayout tabView = Ui.column(this);
            tabView.setGravity(Gravity.CENTER);
            tabIcons[i] = new ImageView(this);
            tabIcons[i].setPadding(0, Theme.px(2), 0, Theme.px(2));
            tabView.addView(tabIcons[i], Ui.lp(Theme.px(84), Theme.px(34)));
            tabNames[i] = Ui.text(this, names[i], 19, Theme.dim);
            Ui.oneLine(tabNames[i]);
            tabNames[i].setGravity(Gravity.CENTER);
            tabNames[i].setPadding(0, Theme.px(2), 0, 0);
            tabView.addView(tabNames[i]);
            tabView.setOnClickListener(v -> show(which));
            tabView.setFocusable(false);
            tabs.addView(tabView, Ui.lp(0, Theme.px(68), 1f));
        }
        tabs.setBackground(Theme.card());
        tabs.setPadding(Theme.px(6), Theme.px(6), Theme.px(6), Theme.px(6));
        LinearLayout.LayoutParams bp = Ui.lp(Ui.MATCH, Ui.WRAP);
        bp.setMargins(Theme.px(10), Theme.px(8), Theme.px(10), 0);
        if (!picking) root.addView(tabs, bp);

        title = Ui.text(this, "", 24, Theme.text);
        title.setPadding(Theme.px(16), Theme.px(14), Theme.px(16), Theme.px(8));
        root.addView(title);

        search = Ui.row(this);
        search.setBackground(Theme.shape(Theme.FIELD, Theme.line, 1, 6));
        search.setPadding(Theme.px(8), 0, Theme.px(4), 0);
        field = new EditText(this);
        field.setBackground(null);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setIncludeFontPadding(false);
        field.setMinHeight(0);
        field.setPadding(Theme.px(8), 0, 0, 0);
        field.setSingleLine(true);
        field.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN
                | EditorInfo.IME_ACTION_DONE);
        field.setTextSize(TypedValue.COMPLEX_UNIT_PX, Theme.textPx(20));
        field.setTypeface(Theme.regular);
        field.setTextColor(Theme.text);
        field.setHintTextColor(Theme.dim);
        field.setHint("Search contacts");
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                reload();
            }
        });
        search.addView(Ui.button(this, R.drawable.ic_search, "Search", () -> field.requestFocus()),
                Ui.lp(Theme.px(48), Theme.px(48)));
        search.addView(field, Ui.lp(0, Ui.MATCH, 1f));
        more = Ui.button(this, R.drawable.ic_more, "Options", this::options);
        search.addView(more,
                Ui.lp(Theme.px(48), Theme.px(48)));
        LinearLayout.LayoutParams sp = Ui.lp(Ui.MATCH, Theme.px(58));
        sp.setMargins(Theme.px(10), Theme.px(8), Theme.px(10), Theme.px(4));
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
        list.setBackground(Theme.card());
        list.setClipToPadding(true);
        list.setPadding(Theme.px(6), Theme.px(6), Theme.px(6), Theme.px(6));
        LinearLayout.LayoutParams lp = Ui.lp(Ui.MATCH, 0, 1f);
        lp.setMargins(Theme.px(10), 0, Theme.px(10), 0);
        root.addView(list, lp);
        hint = Ui.hint(this, "");
        root.addView(hint);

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
        // The selected tab's icon is filled in, the others are outlines.
        int[] icons = {current == CONTACTS ? R.drawable.ic_people_on : R.drawable.ic_people,
                current == HIGHLIGHTS ? R.drawable.ic_star_on : R.drawable.ic_star,
                current == ORGANIZE ? R.drawable.ic_tag_on : R.drawable.ic_tag};
        for (int i = 0; i < 3; i++) {
            boolean on = i == current;
            int color = on ? Theme.text : Theme.dim;
            tabIcons[i].setImageResource(icons[i]);
            tabIcons[i].setImageTintList(ColorStateList.valueOf(color));
            ((View) tabIcons[i].getParent()).setBackground(on ? Theme.shape(Theme.cardHi, 0, 0, 6) : null);
            tabNames[i].setTextColor(color);
        }
        hint.setText(to == CONTACTS ? "OK: open  CALL: call  hold #: menu" : "OK: select  BACK: close");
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
        if (!picking && query.isEmpty()) {
            Item create = item(Icons.PLUS + "  Create contact", null, this::create);
            create.strong = true;
            out.add(create);
        }
        List<Store.Person> all = Store.people(this, query, null);
        if (query.isEmpty()) {
            boolean first = true;
            for (Store.Person p : all) {
                if (!p.starred) continue;
                if (first) out.add(header("Favorites"));
                first = false;
                out.add(person(p));
            }
        }
        String letter = null;
        for (Store.Person p : all) {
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
            Item add = item(Icons.PLUS + "  New label", null, () -> newLabel(account));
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
        box.setBackground(Theme.shape(0xFF1F1F22, 0, 0, 7));
        box.setPadding(Theme.px(16), Theme.px(14), Theme.px(16), Theme.px(14));
        box.addView(Ui.text(this, "New label", 18, Theme.dim));
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setTypeface(Theme.regular);
        name.setTextColor(Theme.text);
        name.setHintTextColor(Theme.dim);
        name.setHint("Name");
        name.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_DONE);
        box.addView(name);
        TextView create = Ui.text(this, "Create", 20, Theme.text);
        create.setGravity(Gravity.CENTER);
        create.setPadding(0, Theme.px(12), 0, Theme.px(12));
        create.setBackground(Theme.shape(Theme.cardHi, Theme.line, 1, 6));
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

    private View row(Item i) {
        if (i.header) {
            TextView t = Ui.text(this, i.title, 18, Theme.dim);
            t.setPadding(Theme.px(8), Theme.px(8), Theme.px(8), Theme.px(2));
            return t;
        }
        LinearLayout r = Ui.row(this);
        r.setBackground(Theme.shape(Theme.surface, Theme.line, 1, 6));
        r.setMinimumHeight(Theme.px(i.avatar != null ? 66 : 56));
        r.setPadding(Theme.px(10), Theme.px(8), Theme.px(12), Theme.px(8));
        if (i.avatar != null) {
            Avatar a = new Avatar(this, 46);
            a.setName(i.avatar);
            if (i.photo != null) a.setPhoto(Uri.parse(i.photo));
            LinearLayout.LayoutParams ap = Ui.lp(Ui.WRAP, Ui.WRAP);
            ap.rightMargin = Theme.px(12);
            r.addView(a, ap);
        }
        LinearLayout col = Ui.column(this);
        TextView name = Ui.text(this, i.title, 20, Theme.text);
        Ui.oneLine(name);
        col.addView(name);
        if (i.sub != null) {
            TextView sub = Ui.text(this, i.sub, i.who != null ? 14 : 15, Theme.dim);
            Ui.oneLine(sub);
            sub.setPadding(0, Theme.px(6), 0, 0);
            col.addView(sub);
        }
        r.addView(col, Ui.lp(0, Ui.WRAP, 1f));
        if (i.right != null) {
            TextView right = Ui.text(this, i.right, 17, Theme.dim);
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
