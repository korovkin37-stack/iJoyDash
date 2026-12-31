package com.vinnineo.ijoydash;

import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.provider.CallLog;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/** v45_36/38: вкладка ТЕЛЕФОН — dialpad слева, справа ПОСЛЕДНИЕ (по умолчанию, п.8) / КОНТАКТЫ.
 *  Фото контактов тянутся с телефона через компаньон (contact_photo_req/photo, п.8).
 *  Набор, контакты и недавние звонки остаются в штатных профилях HFP/PBAP. */
public class PhonePage {
    private final MainActivity m;
    private EditText etNumber, etSearch;
    private LinearLayout contactList, recentList, searchRow;
    private TextView tvBookState, tvRecentState;
    private Button bChipContacts, bChipRecent, bPull;
    private ScrollView svContacts, svRecent;
    private int mode = 0;   // v45_38 (п.8): 0 = последние (по умолчанию), 1 = контакты
    private int contactsCount = 0, recentCount = 0;
    private int contactsGeneration, recentGeneration;
    private final HashMap<String, Bitmap> photoCache = new HashMap<>();
    private final HashSet<String> photoRequested = new HashSet<>();

    public PhonePage(MainActivity m) { this.m = m; }

    public LinearLayout build() {
        String number = etNumber != null ? etNumber.getText().toString() : "";
        String search = etSearch != null ? etSearch.getText().toString() : "";
        contactsGeneration++;
        recentGeneration++;
        LinearLayout root = new LinearLayout(m);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setPadding(m.dp(12), m.dp(12), m.dp(12), m.dp(12));
        root.addView(buildDialpad(), new LinearLayout.LayoutParams(m.dp(360), ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(buildBook(), bookLp());
        etNumber.setText(number);
        etSearch.setText(search);
        return root;
    }

    private LinearLayout.LayoutParams bookLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        p.setMarginStart(m.dp(10));
        return p;
    }

    // ---------------- слева: набор номера ----------------
    private LinearLayout buildDialpad() {
        LinearLayout c = m.mkCard();
        c.addView(m.lab("Набор номера"));
        etNumber = new EditText(m);
        etNumber.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        etNumber.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        etNumber.setFontFeatureSettings("tnum");
        etNumber.setTextColor(m.C_TEXT);
        etNumber.setHintTextColor(m.C_FAINT);
        etNumber.setHint("номер");
        etNumber.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
        etNumber.setSingleLine(true);
        c.addView(etNumber, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        String[][] keys = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"*", "0", "+"}};
        for (String[] row : keys) {
            LinearLayout r = new LinearLayout(m);
            r.setOrientation(LinearLayout.HORIZONTAL);
            for (String k : row) {
                Button b = m.mkBtn(k);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
                b.setOnClickListener(v -> etNumber.append(k));
                r.addView(b, m.lpM(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            c.addView(r);
        }
        LinearLayout rAct = new LinearLayout(m);
        rAct.setOrientation(LinearLayout.HORIZONTAL);
        Button bCall = m.mkBtn("Позвонить");
        bCall.setTextColor(m.C_MINT);
        bCall.setOnClickListener(v -> dial(etNumber.getText().toString()));
        Button bDel = m.mkBtn("Стереть");
        bDel.setOnClickListener(v -> {
            String s = etNumber.getText().toString();
            if (!s.isEmpty()) etNumber.setText(s.substring(0, s.length() - 1));
        });
        rAct.addView(bCall, m.lpM(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        rAct.addView(bDel, m.lpM(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c.addView(rAct);

        TextView hint = DashUi.text(m, "Звонок идёт через Bluetooth телефона. Экран звонка выбирается в настройках звонилки.",
                12, m.C_DIM, false);
        c.addView(hint);
        return c;
    }

    // ---------------- справа: последние / контакты ----------------
    private LinearLayout buildBook() {
        LinearLayout c = m.mkCard();
        LinearLayout chips = new LinearLayout(m);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        // v45_38 (п.8): ПОСЛЕДНИЕ первым и по умолчанию, КОНТАКТЫ вторым
        bChipRecent = m.mkBtn("Последние");
        bChipRecent.setOnClickListener(v -> setMode(0));
        bChipContacts = m.mkBtn("Контакты");
        bChipContacts.setOnClickListener(v -> setMode(1));
        chips.addView(bChipRecent, m.lpM(0, m.dp(40), 1f));
        chips.addView(bChipContacts, m.lpM(0, m.dp(40), 1f));
        c.addView(chips);

        searchRow = new LinearLayout(m);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        etSearch = new EditText(m);
        etSearch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        etSearch.setTextColor(m.C_TEXT);
        etSearch.setHintTextColor(m.C_FAINT);
        etSearch.setHint("поиск: имя или номер");
        etSearch.setSingleLine(true);
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { if (mode == 1) refreshContacts(); }
        });
        bPull = m.mkBtn("Обновить книгу");
        bPull.setOnClickListener(v -> {
            m.phoneCenter.pullPhonebook();
            Toast.makeText(m, "PBAP: выгрузка книги запущена, обновите поиск через несколько секунд",
                    Toast.LENGTH_LONG).show();
        });
        searchRow.addView(etSearch, m.lpW(1f));
        searchRow.addView(bPull, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        c.addView(searchRow);

        tvRecentState = stateLab();
        tvBookState = stateLab();
        c.addView(tvRecentState);
        c.addView(tvBookState);

        svRecent = new ScrollView(m);
        svRecent.setVerticalScrollBarEnabled(true);
        svRecent.setScrollbarFadingEnabled(true);
        recentList = new LinearLayout(m);
        recentList.setOrientation(LinearLayout.VERTICAL);
        svRecent.addView(recentList);
        c.addView(svRecent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        svContacts = new ScrollView(m);
        svContacts.setVerticalScrollBarEnabled(true);
        svContacts.setScrollbarFadingEnabled(true);
        contactList = new LinearLayout(m);
        contactList.setOrientation(LinearLayout.VERTICAL);
        svContacts.addView(contactList);
        c.addView(svContacts, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        applyMode();
        return c;
    }

    private TextView stateLab() {
        TextView state = DashUi.text(m, "", 12, m.C_DIM, false);
        state.setPadding(0, m.dp(4), 0, m.dp(4));
        return state;
    }

    private void setMode(int mode) {
        this.mode = mode;
        applyMode();
        if (mode == 1) refreshContacts(); else refreshRecent();
    }

    private void applyMode() {
        m.btnState(bChipRecent, mode == 0, m.C_CYAN);
        m.btnState(bChipContacts, mode == 1, m.C_CYAN);
        searchRow.setVisibility(mode == 1 ? View.VISIBLE : View.GONE);
        tvBookState.setVisibility(mode == 1 ? View.VISIBLE : View.GONE);
        svContacts.setVisibility(mode == 1 ? View.VISIBLE : View.GONE);
        tvRecentState.setVisibility(mode == 0 ? View.VISIBLE : View.GONE);
        svRecent.setVisibility(mode == 0 ? View.VISIBLE : View.GONE);
    }

    /** Вызывается при показе вкладки — обновляем активный список. */
    public void onTabShown() {
        if (mode == 1) refreshContacts(); else refreshRecent();
    }

    /** Номер из DIAL/CALL-интента или кнопки руля (нет звонка). */
    public void prefill(String number) {
        if (etNumber != null) etNumber.setText(number);
    }

    private void dial(String number) {
        if (number == null || number.trim().isEmpty()) {
            Toast.makeText(m, "Введите номер", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!m.phoneCenter.dial(number.trim()))
            Toast.makeText(m, "Не удалось позвонить — смотрите лог", Toast.LENGTH_SHORT).show();
    }

    // ---------------- фото контактов (п.8) ----------------
    private static String norm(String n) { return n == null ? "" : n.replace(" ", "").replace("-", ""); }

    /** Фото от компаньона: кэшируем и перерисовываем активный список. */
    public void setContactPhoto(String number, Bitmap bmp) {
        if (number == null || bmp == null) return;
        String key = norm(number);
        photoCache.put(key, bmp);
        for (LinearLayout list : new LinearLayout[]{contactList, recentList}) {
            for (int i = 0; i < list.getChildCount(); i++) {
                ImageView image = (ImageView) ((ViewGroup) list.getChildAt(i)).getChildAt(0);
                if (key.equals(image.getTag())) image.setImageBitmap(bmp);
            }
        }
    }

    void clearPhonePhotos() {
        photoRequested.clear();
        photoCache.clear();
        for (LinearLayout list : new LinearLayout[]{contactList, recentList}) {
            for (int i = 0; i < list.getChildCount(); i++) {
                ImageView image = (ImageView) ((ViewGroup) list.getChildAt(i)).getChildAt(0);
                image.setImageResource(R.drawable.ic_contact);
            }
        }
    }

    private void requestPhoto(String number) {
        String key = norm(number);
        if (key.isEmpty() || photoCache.containsKey(key) || photoRequested.contains(key)) return;
        if (!m.phoneHasCap("contact_photo")) return;
        photoRequested.add(key);
        try { m.phoneSend(new org.json.JSONObject().put("t", "contact_photo_req").put("number", number)); }
        catch (Throwable ignored) {}
    }

    // ---------------- контакты ----------------
    private void refreshContacts() {
        final int generation = ++contactsGeneration;
        final String q = etSearch.getText().toString().trim();
        new Thread(() -> {
            final List<PhoneCenter.Contact> list = m.phoneCenter.contacts(q);
            m.handler.post(() -> {
                if (generation == contactsGeneration && mode == 1 && !m.isDestroyed() && !m.isFinishing()) {
                    renderContacts(list, generation);
                }
            });
        }, "phone-book").start();
    }

    private void renderContacts(List<PhoneCenter.Contact> list, int generation) {
        contactsCount = list.size();
        bChipContacts.setText("Контакты · " + contactsCount);
        contactList.removeAllViews();
        tvBookState.setText(list.isEmpty()
                ? "Книга пуста. Телефон подключён по HFP? Нажмите «Обновить книгу» (PBAP)."
                : "Тап по контакту = звонок");
        // v46_6 (п.4): 500 контактов не на UI-потоке разом — рендер чанками по 40
        renderContactsChunk(list, 0, generation);
    }

    private void renderContactsChunk(List<PhoneCenter.Contact> list, int from, int generation) {
        if (generation != contactsGeneration || mode != 1 || m.isDestroyed() || m.isFinishing()) return;
        final int CHUNK = 40;
        int n = list.size();
        for (int i = from; i < n && i < from + CHUNK; i++) {
            PhoneCenter.Contact ct = list.get(i);
            requestPhoto(ct.number);
            addRow(contactList, ct.number,
                    ct.name != null && !ct.name.isEmpty() ? ct.name : ct.number, m.C_TEXT,
                    new String[]{ct.number});
        }
        if (from + CHUNK < n) m.handler.post(() -> renderContactsChunk(list, from + CHUNK, generation));
    }

    // ---------------- последние ----------------
    private void refreshRecent() {
        final int generation = ++recentGeneration;
        new Thread(() -> {
            final List<PhoneCenter.RecentCall> list = m.phoneCenter.recentCalls();
            m.handler.post(() -> {
                if (generation == recentGeneration && mode == 0 && !m.isDestroyed() && !m.isFinishing()) {
                    renderRecent(list, generation);
                }
            });
        }, "phone-recent").start();
    }

    private void renderRecent(List<PhoneCenter.RecentCall> list, int generation) {
        recentCount = list.size();
        bChipRecent.setText("Последние · " + recentCount);
        recentList.removeAllViews();
        tvRecentState.setText(list.isEmpty()
                ? "Нет последних звонков. История приходит с телефона по PBAP после подключения."
                : "Тап по звонку = позвонить");
        renderRecentChunk(list, 0, generation);
    }

    private void renderRecentChunk(List<PhoneCenter.RecentCall> list, int from, int generation) {
        if (generation != recentGeneration || mode != 0 || m.isDestroyed() || m.isFinishing()) return;
        final int CHUNK = 40;
        int n = list.size();
        for (int i = from; i < n && i < from + CHUNK; i++) {
            PhoneCenter.RecentCall r = list.get(i);
            boolean missed = r.type == CallLog.Calls.MISSED_TYPE || r.type == CallLog.Calls.REJECTED_TYPE
                    || r.type == CallLog.Calls.BLOCKED_TYPE;
            requestPhoto(r.number);
            addRow(recentList, r.number,
                    r.name != null && !r.name.isEmpty() ? r.name : r.number,
                    missed ? m.C_RED : m.C_TEXT,
                    new String[]{r.number,
                            typeLabel(r.type) + " · " + PhoneCenter.relativeDate(r.date)
                                    + (r.duration > 0 ? " · " + fmtDur(r.duration) : "")});
        }
        if (from + CHUNK < n) m.handler.post(() -> renderRecentChunk(list, from + CHUNK, generation));
    }

    private static String typeLabel(int type) {
        switch (type) {
            case CallLog.Calls.INCOMING_TYPE: return "входящий";
            case CallLog.Calls.OUTGOING_TYPE: return "исходящий";
            case CallLog.Calls.MISSED_TYPE: return "пропущенный";
            case CallLog.Calls.REJECTED_TYPE: return "отклонённый";
            case CallLog.Calls.BLOCKED_TYPE: return "заблокированный";
            default: return "звонок";
        }
    }

    private static String fmtDur(int sec) {
        return sec / 60 + ":" + String.format(Locale.US, "%02d", sec % 60);
    }

    // ---------------- строка списка: фото + имя + подписи ----------------
    private void addRow(LinearLayout list, String number, String name, int nameColor, String[] subs) {
        LinearLayout row = new LinearLayout(m);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(m.dp(10), m.dp(8), m.dp(10), m.dp(8));
        row.setBackground(DashUi.selectable(m, true));
        row.setFocusable(true);
        row.setOnClickListener(v -> dial(number));

        ImageView photo = new ImageView(m);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        String key = norm(number);
        photo.setTag(key);
        Bitmap bmp = photoCache.get(key);
        if (bmp != null) photo.setImageBitmap(bmp);
        else photo.setImageResource(R.drawable.ic_contact);
        photo.setBackground(DashUi.surface(m, m.C_PANEL2, m.C_LINE, 9));
        photo.setClipToOutline(true);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(m.dp(44), m.dp(44));
        plp.rightMargin = m.dp(10);
        row.addView(photo, plp);

        LinearLayout text = new LinearLayout(m);
        text.setOrientation(LinearLayout.VERTICAL);
        text.addView(nameLine(name, nameColor));
        for (String s : subs) text.addView(subLine(s));
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        list.addView(row, rowLp());
    }

    private LinearLayout.LayoutParams rowLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = m.dp(6);
        return p;
    }

    private TextView nameLine(String text, int color) {
        TextView t = DashUi.text(m, text, 15, color, true);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }

    private TextView subLine(String text) {
        TextView t = DashUi.text(m, text, 12, m.C_DIM, false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }

}
