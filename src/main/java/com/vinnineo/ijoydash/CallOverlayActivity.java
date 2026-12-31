package com.vinnineo.ijoydash;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.provider.ContactsContract;
import android.telecom.Call;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** v45_35: оверлей звонка поверх любого экрана (поднимается нашим InCallService).
 *  Управление — штатным telecom Call; звук — HFP (маршрут в IJoyInCallService). */
public class CallOverlayActivity extends Activity implements IJoyInCallService.Listener {
    private final Handler ui = new Handler();
    private final ExecutorService contactLookup = Executors.newSingleThreadExecutor(r -> new Thread(r, "call-contact"));
    private TextView tvState, tvName, tvNumber, tvDur;
    private ImageView avatarImage, contactPhoto;
    private View photoShade;
    private FrameLayout avatar;
    private LinearLayout contactDetails;
    private TextView avatarInitials;
    private LinearLayout rowActions, dtmfPad;
    private Button bAnswer, bReject, bHangup, bHold, bDtmf;
    private boolean dtmfShown;
    private Call lastCall;
    private long callStartedElapsed = -1;
    private String lastNumber;
    private String lastCallerName;
    private CallContact resolvedContact;
    private long contactGeneration;

    private final Runnable durRun = new Runnable() {
        @Override public void run() { render(); ui.postDelayed(this, 1000); }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Palette.init(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Palette.get().bg);
        scroll.addView(buildUi());
        setContentView(scroll);
    }

    @Override protected void onResume() {
        super.onResume();
        IJoyInCallService.listener = this;
        render();
        if (!isFinishing()) ui.postDelayed(durRun, 1000);
    }

    @Override protected void onPause() {
        if (IJoyInCallService.listener == this) IJoyInCallService.listener = null;
        ui.removeCallbacks(durRun);
        super.onPause();
    }

    @Override protected void onDestroy() {
        contactGeneration++;
        contactLookup.shutdownNow();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override public void onCallsChanged() { ui.post(this::render); }

    // v45_41 (п.7): стандартные telecom-клавиши во время оверлея звонка
    @Override public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        if (telecomKey(keyCode, event)) {
            TelecomKeyPress.rememberDown(event);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override public boolean onKeyUp(int keyCode, android.view.KeyEvent event) {
        if (TelecomKeyPress.consumeUp(event)) return true;
        if (telecomKey(keyCode, event)) return true;
        return super.onKeyUp(keyCode, event);
    }

    private boolean telecomKey(int keyCode, android.view.KeyEvent event) {
        if (event.getRepeatCount() != 0) return false;
        IJoyInCallService s = IJoyInCallService.instance;
        if (s == null) return false;
        switch (keyCode) {
            case android.view.KeyEvent.KEYCODE_CALL:
            case android.view.KeyEvent.KEYCODE_HEADSETHOOK:
                android.telecom.Call c = s.current();
                if (c != null && c.getState() == android.telecom.Call.STATE_RINGING) s.answer();
                else s.hangup();
                return true;
            case android.view.KeyEvent.KEYCODE_ENDCALL:
                android.telecom.Call c2 = s.current();
                if (c2 != null && c2.getState() == android.telecom.Call.STATE_RINGING) s.reject();
                else s.hangup();
                return true;
            default: return false;
        }
    }

    private void render() {
        IJoyInCallService svc = IJoyInCallService.instance;
        Call c = svc != null ? svc.current() : null;
        if (c == null || isFinishing() || isDestroyed()) { finish(); return; }
        Call.Details d = c.getDetails();
        int state = c.getState();
        Uri handle = d != null ? d.getHandle() : null;
        String number = handle != null ? handle.getSchemeSpecificPart() : null;
        String callerName = d != null ? d.getCallerDisplayName() : null;
        boolean callerNameChanged = !Objects.equals(callerName, lastCallerName);
        lastCallerName = callerName;
        if (c != lastCall || state == Call.STATE_DISCONNECTED) callStartedElapsed = -1;
        if (c != lastCall || !Objects.equals(number, lastNumber)) {
            lastCall = c;
            lastNumber = number;
            resolvedContact = null;
            tvNumber.setText(number == null || number.isEmpty() ? "неизвестный номер" : number);
            showCurrentContact();
            long generation = ++contactGeneration;
            if (handle != null && "tel".equals(handle.getScheme()) && number != null && !number.isEmpty()) {
                contactLookup.execute(() -> {
                    CallContact contact = loadContact(number);
                    ui.post(() -> {
                        if (contact != null && generation == contactGeneration && !isFinishing() && !isDestroyed()) {
                            resolvedContact = contact;
                            showCurrentContact();
                        }
                    });
                });
            }
        } else if (callerNameChanged) {
            showCurrentContact();
        }
        boolean incoming = state == Call.STATE_RINGING;
        boolean active = state == Call.STATE_ACTIVE;
        boolean holding = state == Call.STATE_HOLDING;
        boolean dialing = state == Call.STATE_DIALING || state == Call.STATE_CONNECTING;
        String st = incoming ? "ВХОДЯЩИЙ ЗВОНОК"
                : dialing ? "НАБОР НОМЕРА…"
                : active ? "РАЗГОВОР"
                : holding ? "УДЕРЖАНИЕ"
                : state == Call.STATE_DISCONNECTED ? "ЗВОНОК ЗАВЕРШЁН" : "ЗВОНОК";
        tvState.setText(st);
        Palette palette = Palette.get();
        boolean hasPhoto = contactPhoto.getVisibility() == View.VISIBLE;
        tvState.setTextColor(hasPhoto ? (incoming ? 0xFF83DFB9 : holding ? 0xFFF5C984 : 0xFF8BE7EF)
                : incoming ? palette.mint : holding ? palette.amber : palette.cyan);
        if (active) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (callStartedElapsed < 0) {
                long connected = d != null ? d.getConnectTimeMillis() : 0;
                long estimate = connected > 0 ? System.currentTimeMillis() - connected : 0;
                // При позднем открытии принимаем разовую оценку, только если она правдоподобна.
                callStartedElapsed = now - (estimate > 0 && estimate <= Math.min(now, 30 * 60_000L) ? estimate : 0);
            }
            long s = (now - callStartedElapsed) / 1000;
            tvDur.setText(String.format(Locale.US, "%d:%02d", s / 60, s % 60));
        }
        tvDur.setVisibility(active ? View.VISIBLE : View.GONE);
        bAnswer.setVisibility(incoming ? ViewGroup.VISIBLE : ViewGroup.GONE);
        bReject.setVisibility(incoming ? ViewGroup.VISIBLE : ViewGroup.GONE);
        bHangup.setVisibility(incoming || state == Call.STATE_DISCONNECTED ? ViewGroup.GONE : ViewGroup.VISIBLE);
        bHold.setVisibility(active || holding ? ViewGroup.VISIBLE : ViewGroup.GONE);
        bHold.setText(holding ? "СНЯТЬ С УДЕРЖАНИЯ" : "УДЕРЖАТЬ");
        bDtmf.setVisibility(active ? ViewGroup.VISIBLE : ViewGroup.GONE);
        if (!active && dtmfShown) { dtmfShown = false; dtmfPad.setVisibility(ViewGroup.GONE); }
    }

    private static final class CallContact {
        final String name;
        final Bitmap photo;

        CallContact(String name, Bitmap photo) {
            this.name = name;
            this.photo = photo;
        }
    }

    /** Телефонная книга ГУ: PBAP-контакты доступны через штатный ContactsProvider. */
    private CallContact loadContact(String number) {
        Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
        String[] columns = {ContactsContract.PhoneLookup.DISPLAY_NAME,
                ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI, ContactsContract.PhoneLookup.PHOTO_URI};
        String name, thumbnail, fullPhoto;
        try (Cursor c = getContentResolver().query(uri, columns, null, null, null)) {
            if (c == null || !c.moveToFirst()) return null;
            name = c.getString(0);
            thumbnail = c.getString(1);
            fullPhoto = c.getString(2);
        } catch (RuntimeException e) {
            return null;
        }
        Bitmap photo = decodePhoto(fullPhoto);
        if (photo == null && !Objects.equals(fullPhoto, thumbnail)) photo = decodePhoto(thumbnail);
        return new CallContact(name, photo);
    }

    private Bitmap decodePhoto(String path) {
        if (path == null || path.isEmpty()) return null;
        try {
            ImageDecoder.Source source = ImageDecoder.createSource(getContentResolver(), Uri.parse(path));
            int limit = Math.min(768, Math.max(getResources().getDisplayMetrics().heightPixels,
                    getResources().getDisplayMetrics().widthPixels / 2));
            return ImageDecoder.decodeBitmap(source, (decoder, info, ignored) -> {
                int width = info.getSize().getWidth();
                int height = info.getSize().getHeight();
                int largest = Math.max(width, height);
                if (largest > limit && limit > 0) {
                    float scale = (float) limit / largest;
                    decoder.setTargetSize(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
                }
            });
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        }
    }

    private void showCurrentContact() {
        CallContact contact = resolvedContact;
        String name = contact != null && contact.name != null && !contact.name.trim().isEmpty() ? contact.name : lastCallerName;
        Bitmap photo = contact != null ? contact.photo : null;
        tvName.setText(name);
        tvName.setVisibility(name == null || name.trim().isEmpty() ? View.GONE : View.VISIBLE);
        boolean hasPhoto = photo != null;
        Palette colors = Palette.get();
        contactPhoto.setImageBitmap(photo);
        contactPhoto.setVisibility(hasPhoto ? View.VISIBLE : View.GONE);
        photoShade.setVisibility(hasPhoto ? View.VISIBLE : View.GONE);
        avatar.setVisibility(hasPhoto ? View.GONE : View.VISIBLE);
        contactDetails.setGravity(hasPhoto ? Gravity.START : Gravity.CENTER_HORIZONTAL);
        for (TextView text : new TextView[]{tvState, tvName, tvNumber, tvDur}) {
            text.setGravity(hasPhoto ? Gravity.START : Gravity.CENTER_HORIZONTAL);
            text.setShadowLayer(hasPhoto ? dp(3) : 0, 0, dp(1), Color.BLACK);
        }
        tvName.setTextColor(hasPhoto ? Color.WHITE : colors.text);
        tvNumber.setTextColor(hasPhoto ? 0xFFE0ECF4 : colors.dim);
        tvDur.setTextColor(hasPhoto ? 0xFFE0ECF4 : colors.dim);
        FrameLayout.LayoutParams detailsParams = (FrameLayout.LayoutParams) contactDetails.getLayoutParams();
        detailsParams.gravity = hasPhoto ? Gravity.BOTTOM : Gravity.CENTER;
        contactDetails.setLayoutParams(detailsParams);

        String initials = initials(name);
        avatarInitials.setText(initials);
        avatarInitials.setVisibility(initials.isEmpty() ? View.GONE : View.VISIBLE);
        avatarImage.setVisibility(initials.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private static String initials(String name) {
        if (name == null) return "";
        String[] words = name.trim().split("\\s+");
        StringBuilder text = new StringBuilder(2);
        for (String word : words) {
            if (!word.isEmpty() && Character.isLetter(word.codePointAt(0))) {
                text.appendCodePoint(word.codePointAt(0));
                if (text.codePointCount(0, text.length()) == 2) break;
            }
        }
        return text.toString().toUpperCase(Locale.getDefault());
    }

    private LinearLayout buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBaselineAligned(false);
        Palette palette = Palette.get();
        root.setBackgroundColor(palette.bg);
        root.setPadding(dp(14), dp(14), dp(14), dp(14));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setGravity(Gravity.CENTER);
        actions.setPadding(dp(12), dp(10), dp(12), dp(10));
        actions.setBackground(DashUi.surface(this, palette.panel, palette.line, 12));
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(0, -1, 1);
        actionParams.setMarginEnd(dp(12));
        root.addView(actions, actionParams);

        FrameLayout contact = new FrameLayout(this);
        contact.setBackground(DashUi.surface(this, palette.panel, palette.line, 12));
        contact.setClipToOutline(true);
        root.addView(contact, new LinearLayout.LayoutParams(0, -1, 1));
        contactPhoto = new ImageView(this);
        contactPhoto.setScaleType(ImageView.ScaleType.CENTER_CROP);
        contactPhoto.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        contact.addView(contactPhoto, new FrameLayout.LayoutParams(-1, -1));
        photoShade = new View(this);
        photoShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x000D141B, 0x200D141B, 0xFC0D141B}));
        contact.addView(photoShade, new FrameLayout.LayoutParams(-1, -1));
        contactDetails = new LinearLayout(this);
        contactDetails.setOrientation(LinearLayout.VERTICAL);
        contactDetails.setPadding(dp(18), dp(12), dp(18), dp(16));
        contact.addView(contactDetails, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        tvState = lab(14, palette.cyan);
        tvState.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        contactDetails.addView(tvState, lpWrap());
        avatar = new FrameLayout(this);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(palette.panel2);
        circle.setStroke(dp(1), palette.line);
        avatar.setBackground(circle);
        avatar.setClipToOutline(true);
        avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        avatarImage = new ImageView(this);
        int inset = dp(23);
        avatarImage.setPadding(inset, inset, inset, inset);
        avatarImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        avatarImage.setImageTintList(ColorStateList.valueOf(palette.cyan));
        avatarImage.setImageResource(R.drawable.ic_call_contact);
        FrameLayout.LayoutParams imageLp = new FrameLayout.LayoutParams(-1, -1);
        imageLp.setMargins(dp(2), dp(2), dp(2), dp(2));
        avatar.addView(avatarImage, imageLp);
        avatarInitials = lab(29, palette.cyan);
        avatarInitials.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        avatar.addView(avatarInitials, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams avatarLp = new LinearLayout.LayoutParams(dp(88), dp(88));
        avatarLp.topMargin = dp(6);
        avatarLp.bottomMargin = dp(12);
        contactDetails.addView(avatar, avatarLp);
        tvName = lab(30, palette.text);
        tvName.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tvName.setMaxLines(2);
        tvName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        contactDetails.addView(tvName, lpWrap());
        tvNumber = lab(22, palette.dim);
        tvNumber.setMaxLines(2);
        tvNumber.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvNumber.setAutoSizeTextTypeUniformWithConfiguration(14, 22, 1, TypedValue.COMPLEX_UNIT_SP);
        tvNumber.setTextDirection(View.TEXT_DIRECTION_LTR);
        contactDetails.addView(tvNumber, lpWrap());
        tvDur = lab(18, palette.dim);
        contactDetails.addView(tvDur, lpWrap());
        showCurrentContact();

        rowActions = new LinearLayout(this);
        rowActions.setOrientation(LinearLayout.HORIZONTAL);
        rowActions.setGravity(Gravity.CENTER);
        bAnswer = btn("Ответить", palette.mint, true);
        bAnswer.setOnClickListener(v -> { IJoyInCallService s = IJoyInCallService.instance; if (s != null) s.answer(); });
        bReject = btn("Отклонить", palette.red, true);
        bReject.setOnClickListener(v -> { IJoyInCallService s = IJoyInCallService.instance; if (s != null) s.reject(); });
        bHangup = btn("Завершить", palette.red, true);
        bHangup.setOnClickListener(v -> { IJoyInCallService s = IJoyInCallService.instance; if (s != null) s.hangup(); });
        bHold = btn("Удержать", palette.amber, false);
        bHold.setOnClickListener(v -> {
            IJoyInCallService s = IJoyInCallService.instance;
            Call c = s != null ? s.current() : null;
            if (s != null && c != null) s.hold(c.getState() != Call.STATE_HOLDING);
        });
        bDtmf = btn("Тоновый набор", palette.cyan, false);
        bDtmf.setOnClickListener(v -> {
            dtmfShown = !dtmfShown;
            dtmfPad.setVisibility(dtmfShown ? ViewGroup.VISIBLE : ViewGroup.GONE);
        });
        rowActions.addView(bAnswer, btnLp());
        rowActions.addView(bReject, btnLp());
        rowActions.addView(bHold, btnLp());
        rowActions.addView(bDtmf, btnLp());
        actions.addView(rowActions, new LinearLayout.LayoutParams(-1, -2));

        dtmfPad = new LinearLayout(this);
        dtmfPad.setOrientation(LinearLayout.VERTICAL);
        dtmfPad.setGravity(Gravity.CENTER);
        dtmfPad.setVisibility(ViewGroup.GONE);
        String[][] keys = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"*", "0", "#"}};
        for (String[] row : keys) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER);
            for (String k : row) {
                Button b = btn(k, palette.text, false);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
                b.setOnClickListener(v -> { IJoyInCallService s = IJoyInCallService.instance; if (s != null) s.dtmf(k.charAt(0)); });
                r.addView(b, btnLp());
            }
            dtmfPad.addView(r);
        }
        actions.addView(dtmfPad, new LinearLayout.LayoutParams(-1, -2));
        actions.addView(bHangup, new LinearLayout.LayoutParams(-1, -2));
        return root;
    }

    private TextView lab(int sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(Typeface.DEFAULT);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private Button btn(String text, int color, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(primary ? (Color.luminance(color) > 0.179f ? Color.BLACK : Color.WHITE) : color);
        b.setAllCaps(false);
        b.setMinHeight(dp(44)); b.setMinimumHeight(dp(44));
        b.setPadding(dp(7), dp(5), dp(7), dp(5));
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(primary ? color : Palette.get().panel2);
        g.setCornerRadius(dp(8));
        g.setStroke(1, color);
        b.setBackgroundDrawable(g);
        b.setBackgroundTintList(null);   // v46_3
        return b;
    }

    private LinearLayout.LayoutParams btnLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        p.setMargins(dp(4), dp(3), dp(4), dp(3));
        return p;
    }

    private LinearLayout.LayoutParams lpWrap() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(6);
        return p;
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
}
