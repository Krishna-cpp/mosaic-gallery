package com.mosaic.gallery;

import android.app.Activity;
import android.content.Intent;
import android.os.Parcelable;
import android.text.InputType;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.DateFormat;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity implements MosaicView.Listener, PagerView.Listener {

    private static final String IMG = "android.permission.READ_MEDIA_IMAGES";
    private static final String SEL = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED";
    private static final String OLD = "android.permission.READ_EXTERNAL_STORAGE";
    private static final String[] SEGS = {"Years", "Months", "Days", "All Photos"};

    private Store st;
    private MosaicView mv;
    private PagerView pv;
    private Segmented seg;
    private FrameLayout root, viewer;
    private LinearLayout top, vtop, perm;
    private TextView title, sub, vtitle, vsub, banner, permBtn;
    private FrameLayout sheetLayer;
    private LinearLayout sheetCard;
    private int insetIme;
    private boolean making;

    private ArrayList<Photo> photos = new ArrayList<>();
    private final Handler h = new Handler(Looper.getMainLooper());
    private ContentObserver obs;
    private boolean loading, minisLoaded, everLoaded;
    private int progDone, progTotal;
    private int insetTop, insetBottom;
    private float dp;

    private final NumberFormat nf = NumberFormat.getIntegerInstance();
    private final DateFormat dayFmt = DateFormat.getDateInstance(DateFormat.LONG);
    private final DateFormat timeFmt = DateFormat.getTimeInstance(DateFormat.SHORT);
    private final SimpleDateFormat weekFmt = new SimpleDateFormat("EEEE", Locale.getDefault());
    private final SimpleDateFormat monFmt = new SimpleDateFormat("MMM yyyy", Locale.getDefault());

    private final Runnable reload = this::load;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        st = new Store(this);
        buildUi();
        setContentView(root);
        edgeToEdge();
    }

    /* ---------------- UI ---------------- */

    private int col(int id) { return getColor(id); }

    private TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(bold ? "sans-serif" : "sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private GradientDrawable pill(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(col(R.color.bg));

        mv = new MosaicView(this, st);
        mv.ls = this;
        root.addView(mv, new FrameLayout.LayoutParams(-1, -1));

        // large iOS-style title over a soft fade
        top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        int bg = col(R.color.bg);
        top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{(bg & 0x00FFFFFF) | 0xF5000000, (bg & 0x00FFFFFF) | 0xCC000000, bg & 0x00FFFFFF}));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        int shadow = (bg & 0x00FFFFFF) | 0xCC000000;
        title = text(32, col(R.color.label), true);
        title.setLetterSpacing(-0.01f);
        title.setText("Library");
        title.setShadowLayer(10 * dp, 0, 0, shadow);
        sub = text(15, col(R.color.label), false);
        sub.setAlpha(0.8f);
        sub.setShadowLayer(8 * dp, 0, 0, shadow);
        titles.addView(title);
        titles.addView(sub);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        TextView post = text(15, col(R.color.label), true);
        post.setText("Post");
        post.setGravity(Gravity.CENTER);
        post.setBackground(pill(col(R.color.chip), 17 * dp));
        post.setPadding((int) (16 * dp), 0, (int) (16 * dp), 0);
        post.setOnClickListener(v -> openPost());
        post.setContentDescription("Make Instagram slides");
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, (int) (34 * dp));
        pl.leftMargin = (int) (12 * dp);
        head.addView(post, pl);
        top.addView(head);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        banner = text(14, col(R.color.label), false);
        banner.setSingleLine(false);
        banner.setGravity(Gravity.CENTER);
        banner.setText("Mosaic can only see some of your photos. Tap to allow all.");
        banner.setBackground(pill(col(R.color.chip), 14 * dp));
        banner.setPadding((int) (16 * dp), (int) (10 * dp), (int) (16 * dp), (int) (10 * dp));
        banner.setVisibility(View.GONE);
        banner.setOnClickListener(v -> ask());
        root.addView(banner, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));

        seg = new Segmented(this, SEGS);
        seg.ls = i -> mv.zoomPreset(presetScale(i));
        root.addView(seg, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));

        buildPermission();
        buildViewer();
    }

    private void buildPermission() {
        perm = new LinearLayout(this);
        perm.setOrientation(LinearLayout.VERTICAL);
        perm.setGravity(Gravity.CENTER);
        perm.setBackgroundColor(col(R.color.bg));
        perm.setPadding((int) (32 * dp), 0, (int) (32 * dp), 0);
        perm.setClickable(true);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_fg);
        perm.addView(icon, new LinearLayout.LayoutParams((int) (140 * dp), (int) (140 * dp)));

        TextView t = text(28, col(R.color.label), true);
        t.setSingleLine(false);
        t.setGravity(Gravity.CENTER);
        t.setText("See all your photos at once");
        perm.addView(t);

        TextView body = text(16, col(R.color.label2), false);
        body.setSingleLine(false);
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(0, 1.2f);
        body.setText("Mosaic lays out every photo on your phone as one giant grid, oldest to newest. Pinch in until it's a single picture. Your photos never leave your phone.");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = (int) (10 * dp);
        lp.bottomMargin = (int) (28 * dp);
        perm.addView(body, lp);

        permBtn = text(17, 0xFFFFFFFF, true);
        permBtn.setGravity(Gravity.CENTER);
        permBtn.setText("Allow Access to Photos");
        permBtn.setBackground(pill(col(R.color.blue), 14 * dp));
        permBtn.setPadding((int) (24 * dp), 0, (int) (24 * dp), 0);
        permBtn.setOnClickListener(v -> ask());
        perm.addView(permBtn, new LinearLayout.LayoutParams(-1, (int) (52 * dp)));

        perm.setVisibility(View.GONE);
        root.addView(perm, new FrameLayout.LayoutParams(-1, -1));
    }

    private void buildViewer() {
        viewer = new FrameLayout(this);
        viewer.setVisibility(View.GONE);
        pv = new PagerView(this, st);
        pv.ls = this;
        viewer.addView(pv, new FrameLayout.LayoutParams(-1, -1));

        vtop = new LinearLayout(this);
        vtop.setOrientation(LinearLayout.HORIZONTAL);
        vtop.setGravity(Gravity.CENTER_VERTICAL);
        int bg = col(R.color.bg);
        vtop.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{(bg & 0x00FFFFFF) | 0xE6000000, bg & 0x00FFFFFF}));

        TextView back = text(26, col(R.color.blue), false);
        back.setText("\u2039");
        back.setGravity(Gravity.CENTER);
        back.setPadding(0, 0, 0, (int) (3 * dp));
        back.setBackground(pill(col(R.color.chip), 22 * dp));
        back.setOnClickListener(v -> closeViewer());
        back.setContentDescription("Back to library");
        vtop.addView(back, new LinearLayout.LayoutParams((int) (44 * dp), (int) (44 * dp)));

        LinearLayout tt = new LinearLayout(this);
        tt.setOrientation(LinearLayout.VERTICAL);
        tt.setGravity(Gravity.CENTER_HORIZONTAL);
        vtitle = text(17, col(R.color.label), true);
        vsub = text(13, col(R.color.label2), false);
        tt.addView(vtitle);
        tt.addView(vsub);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1);
        tl.rightMargin = (int) (44 * dp);
        vtop.addView(tt, tl);

        viewer.addView(vtop, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        root.addView(viewer, new FrameLayout.LayoutParams(-1, -1));
    }

    private void edgeToEdge() {
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            int f = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!night) f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            root.setSystemUiVisibility(f);
        }
        getWindow().setNavigationBarContrastEnforced(false);
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            insetTop = ins.getSystemWindowInsetTop();
            insetBottom = ins.getSystemWindowInsetBottom();
            insetIme = Build.VERSION.SDK_INT >= 30 ? ins.getInsets(WindowInsets.Type.ime()).bottom : insetBottom;
            applyInsets();
            return ins;
        });
        root.requestApplyInsets();
    }

    private void applyInsets() {
        int d8 = (int) (8 * dp), d20 = (int) (20 * dp);
        top.setPadding(d20, insetTop + d8, d20, (int) (40 * dp));
        vtop.setPadding((int) (12 * dp), insetTop + (int) (6 * dp), (int) (12 * dp), (int) (14 * dp));
        FrameLayout.LayoutParams sp = (FrameLayout.LayoutParams) seg.getLayoutParams();
        sp.bottomMargin = insetBottom + (int) (18 * dp);
        seg.setLayoutParams(sp);
        FrameLayout.LayoutParams bp = (FrameLayout.LayoutParams) banner.getLayoutParams();
        bp.bottomMargin = insetBottom + (int) (18 * dp) + (int) (38 * dp) + (int) (12 * dp);
        bp.leftMargin = bp.rightMargin = d20;
        banner.setLayoutParams(bp);
        if (sheetCard != null) sheetCard.setPadding(d20, (int) (14 * dp), d20, Math.max(insetBottom, insetIme) + d20);
    }

    /* ---------------- permission ---------------- */

    private String[] perms() {
        if (Build.VERSION.SDK_INT >= 34) return new String[]{IMG, SEL};
        if (Build.VERSION.SDK_INT >= 33) return new String[]{IMG};
        return new String[]{OLD};
    }

    private boolean has(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    /** 2 = all photos, 1 = only some (Android 14 "select photos"), 0 = none. */
    private int access() {
        if (has(perms()[0])) return 2;
        if (Build.VERSION.SDK_INT >= 34 && has(SEL)) return 1;
        return 0;
    }

    private void ask() {
        SharedPreferences sp = getSharedPreferences("m", MODE_PRIVATE);
        boolean asked = sp.getBoolean("asked", false);
        if (asked && access() == 0 && !shouldShowRequestPermissionRationale(perms()[0])) {
            // the user said "don't allow" twice: only Settings can change it now
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
            return;
        }
        sp.edit().putBoolean("asked", true).apply();
        requestPermissions(perms(), 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] res) {
        super.onRequestPermissionsResult(code, p, res);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        int a = access();
        boolean asked = getSharedPreferences("m", MODE_PRIVATE).getBoolean("asked", false);
        permBtn.setText(asked && a == 0 && !shouldShowRequestPermissionRationale(perms()[0]) ? "Open Settings" : "Allow Access to Photos");
        perm.setVisibility(a == 0 ? View.VISIBLE : View.GONE);
        banner.setVisibility(a == 1 ? View.VISIBLE : View.GONE);
        if (a > 0) {
            if (obs == null) {
                obs = new ContentObserver(h) {
                    @Override
                    public void onChange(boolean selfChange) {
                        h.removeCallbacks(reload);
                        h.postDelayed(reload, 1500);
                    }
                };
                getContentResolver().registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, obs);
            }
            load();
        } else if (!asked) {
            ask();
        }
    }

    /* ---------------- loading ---------------- */

    private void load() {
        if (loading) return;
        loading = true;
        new Thread(() -> {
            if (!minisLoaded) { st.loadMinis(); minisLoaded = true; }
            final ArrayList<Photo> list = Store.query(getContentResolver());
            h.post(() -> {
                loading = false;
                everLoaded = true;
                if (!same(list)) {
                    photos = list;
                    mv.setPhotos(list);
                }
                updateTitle();
            });
        }, "query").start();
    }

    private boolean same(ArrayList<Photo> list) {
        if (list.size() != photos.size()) return false;
        for (int i = 0; i < list.size(); i++) if (list.get(i).id != photos.get(i).id) return false;
        return true;
    }

    /* ---------------- titles & zoom presets ---------------- */

    private float presetScale(int i) {
        float w = mv.getWidth();
        switch (i) {
            case 0: return mv.fitS();
            case 1: return w / 18f;
            case 2: return w / 7f;
            default: return w / 3f;
        }
    }

    private void setIfChanged(TextView t, String s) {
        if (!s.contentEquals(t.getText())) t.setText(s);
    }

    private void updateTitle() {
        int n = photos.size();
        if (n == 0) {
            setIfChanged(title, "Library");
            setIfChanged(sub, everLoaded ? "No photos yet" : "");
            return;
        }
        if (mv.s < mv.fitS() * 1.6f) {
            setIfChanged(title, "Library");
            String s = nf.format(n) + (n == 1 ? " Photo" : " Photos");
            String a = monFmt.format(new Date(photos.get(0).date)), b = monFmt.format(new Date(photos.get(n - 1).date));
            s += "  \u00B7  " + (a.equals(b) ? a : a + " \u2013 " + b);
            if (progTotal > 0 && progDone < progTotal) s = "Getting thumbnails " + nf.format(progDone) + " of " + nf.format(progTotal);
            setIfChanged(sub, s);
        } else {
            int i = mv.centerIndex();
            if (i >= 0) {
                Date d = new Date(photos.get(i).date);
                setIfChanged(title, dayFmt.format(d));
                setIfChanged(sub, weekFmt.format(d) + "  \u00B7  " + timeFmt.format(d));
            }
        }
        // highlight the preset closest to the current zoom
        int best = 0;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < SEGS.length; i++) {
            double d = Math.abs(Math.log(mv.s / Math.max(1e-3f, presetScale(i))));
            if (d < bd) { bd = d; best = i; }
        }
        seg.select(best, true);
    }

    @Override
    public void onCamera() {
        updateTitle();
    }

    @Override
    public void onProgress(int done, int total) {
        progDone = done;
        progTotal = total;
        updateTitle();
    }

    /* ---------------- viewer ---------------- */

    @Override
    public void onOpen(int index) {
        pv.show(photos, index);
        vtop.setVisibility(View.VISIBLE);
        setViewerTitle(index);
        viewer.setAlpha(0f);
        viewer.setVisibility(View.VISIBLE);
        viewer.animate().alpha(1f).setDuration(180).start();
    }

    private void setViewerTitle(int i) {
        if (i < 0 || i >= photos.size()) return;
        Date d = new Date(photos.get(i).date);
        vtitle.setText(dayFmt.format(d));
        vsub.setText(timeFmt.format(d) + "  \u00B7  " + nf.format(i + 1) + " of " + nf.format(photos.size()));
    }

    private void closeViewer() {
        mv.focusOn(pv.idx);
        viewer.animate().alpha(0f).setDuration(160).withEndAction(() -> viewer.setVisibility(View.GONE)).start();
    }

    @Override
    public void onIndex(int i) {
        setViewerTitle(i);
    }

    @Override
    public void onClose() {
        closeViewer();
    }

    @Override
    public void onTapChrome() {
        vtop.setVisibility(pv.isImmersive() ? View.GONE : View.VISIBLE);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (sheetLayer != null) closeSheet();
        else if (viewer.getVisibility() == View.VISIBLE) closeViewer();
        else super.onBackPressed();
    }

    /* ---------------- bottom sheet ---------------- */

    private LinearLayout openSheet(String heading) {
        closeSheet();
        sheetLayer = new FrameLayout(this);
        sheetLayer.setBackgroundColor(0x66000000);
        sheetLayer.setOnClickListener(v -> { if (!making) closeSheet(); });

        sheetCard = new LinearLayout(this);
        sheetCard.setOrientation(LinearLayout.VERTICAL);
        sheetCard.setClickable(true);
        GradientDrawable g = new GradientDrawable();
        g.setColor(col(R.color.sheet));
        float r = 16 * dp;
        g.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheetCard.setBackground(g);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = text(20, col(R.color.label), true);
        t.setText(heading);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        TextView done = text(17, col(R.color.blue), true);
        done.setText("Done");
        done.setPadding((int) (12 * dp), (int) (8 * dp), 0, (int) (8 * dp));
        done.setOnClickListener(v -> { if (!making) closeSheet(); });
        head.addView(done);
        sheetCard.addView(head);

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        sv.addView(body);
        sheetCard.addView(sv, new LinearLayout.LayoutParams(-1, -2));

        sheetLayer.addView(sheetCard, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(sheetLayer, new FrameLayout.LayoutParams(-1, -1));
        applyInsets();
        sheetCard.setTranslationY(600 * dp);
        sheetCard.animate().translationY(0).setDuration(260).start();
        return body;
    }

    private void closeSheet() {
        if (sheetLayer == null) return;
        hideKeyboard();
        final FrameLayout layer = sheetLayer;
        sheetLayer = null;
        sheetCard = null;
        layer.animate().alpha(0f).setDuration(180).withEndAction(() -> root.removeView(layer)).start();
    }

    private void hideKeyboard() {
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    private TextView body(LinearLayout parent, String s, int color, float sp, int topMarginDp) {
        TextView t = text(sp, color, false);
        t.setSingleLine(false);
        t.setLineSpacing(0, 1.15f);
        t.setText(s);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = (int) (topMarginDp * dp);
        parent.addView(t, lp);
        return t;
    }

    /* ---------------- Instagram slides ---------------- */

    private int slides = 9;

    private void openPost() {
        final int n = photos.size();
        if (n == 0) return;
        LinearLayout b = openSheet("Instagram post");
        String a = monFmt.format(new Date(photos.get(0).date)), z = monFmt.format(new Date(photos.get(n - 1).date));
        body(b, "Turns your " + nf.format(n) + " photos (" + (a.equals(z) ? a : a + " \u2013 " + z)
                + ") into carousel slides, oldest first. Each slide is 1080\u00D71350, Instagram's tall size.",
                col(R.color.label2), 15, 6);

        body(b, "CAPTION ON SLIDE 1", col(R.color.label2), 12, 20);
        final EditText cap = new EditText(this);
        cap.setHint("semester dump");
        cap.setSingleLine(true);
        cap.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        cap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        cap.setTextColor(col(R.color.label));
        cap.setHintTextColor(col(R.color.label2));
        cap.setBackground(pill(col(R.color.row), 12 * dp));
        cap.setPadding((int) (14 * dp), 0, (int) (14 * dp), 0);
        String saved = getSharedPreferences("m", MODE_PRIVATE).getString("caption", "");
        cap.setText(saved);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, (int) (48 * dp));
        cl.topMargin = (int) (6 * dp);
        b.addView(cap, cl);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(pill(col(R.color.row), 12 * dp));
        row.setPadding((int) (14 * dp), 0, (int) (8 * dp), 0);
        TextView lab = text(17, col(R.color.label), false);
        lab.setText("Slides");
        row.addView(lab, new LinearLayout.LayoutParams(0, -2, 1));
        final TextView count = text(17, col(R.color.label), true);
        count.setGravity(Gravity.CENTER);
        slides = Math.max(1, Math.min(slides, Math.min(20, n)));
        count.setText(String.valueOf(slides));
        final TextView minus = stepper("\u2212"), plus = stepper("+");
        row.addView(minus, new LinearLayout.LayoutParams((int) (44 * dp), (int) (36 * dp)));
        row.addView(count, new LinearLayout.LayoutParams((int) (44 * dp), -2));
        row.addView(plus, new LinearLayout.LayoutParams((int) (44 * dp), (int) (36 * dp)));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, (int) (52 * dp));
        rl.topMargin = (int) (12 * dp);
        b.addView(row, rl);
        body(b, "Instagram allows up to 20. About " + nf.format(Math.max(1, n / slides)) + " photos per slide right now.",
                col(R.color.label2), 13, 6);
        final TextView hint = (TextView) b.getChildAt(b.getChildCount() - 1);
        View.OnClickListener upd = v -> hint.setText("Instagram allows up to 20. About " + nf.format(Math.max(1, n / slides)) + " photos per slide right now.");
        minus.setOnClickListener(v -> { slides = Math.max(1, slides - 1); count.setText(String.valueOf(slides)); upd.onClick(v); });
        plus.setOnClickListener(v -> { slides = Math.min(Math.min(20, n), slides + 1); count.setText(String.valueOf(slides)); upd.onClick(v); });

        final TextView go = text(17, 0xFFFFFFFF, true);
        go.setGravity(Gravity.CENTER);
        go.setText("Make Slides");
        go.setBackground(pill(col(R.color.blue), 14 * dp));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, (int) (52 * dp));
        gl.topMargin = (int) (20 * dp);
        b.addView(go, gl);
        final TextView status = body(b, "", col(R.color.label2), 14, 10);
        status.setGravity(Gravity.CENTER);

        final ArrayList<Photo> list = photos;
        go.setOnClickListener(v -> {
            if (making) return;
            hideKeyboard();
            final String text = cap.getText().toString();
            getSharedPreferences("m", MODE_PRIVATE).edit().putString("caption", text).apply();
            making = true;
            go.setAlpha(0.6f);
            go.setText("Making slides\u2026");
            final int count0 = slides;
            new Thread(() -> {
                ArrayList<Uri> uris = null;
                String err = null;
                try {
                    uris = PostMaker.make(st, list, count0, text, (d, t) -> h.post(() ->
                            go.setText("Making slides\u2026 " + (int) (100L * d / Math.max(1, t)) + "%")));
                } catch (Throwable e) {
                    err = e.getMessage();
                }
                final ArrayList<Uri> res = uris;
                final String fail = err;
                h.post(() -> {
                    making = false;
                    go.setAlpha(1f);
                    if (res == null) {
                        go.setText("Try Again");
                        status.setText("Couldn't make the slides" + (fail != null ? ": " + fail : "."));
                        return;
                    }
                    status.setText("Saved " + res.size() + " slides to your gallery, in Pictures \u203A Mosaic.");
                    go.setText("Share to Instagram");
                    go.setOnClickListener(x -> share(res));
                    share(res);
                });
            }, "post").start();
        });
    }

    private TextView stepper(String s) {
        TextView t = text(20, col(R.color.blue), true);
        t.setText(s);
        t.setGravity(Gravity.CENTER);
        t.setBackground(pill(col(R.color.sheet), 10 * dp));
        return t;
    }

    private void share(ArrayList<Uri> uris) {
        Intent i = new Intent(Intent.ACTION_SEND_MULTIPLE);
        i.setType("image/jpeg");
        i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<Parcelable>(uris));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(i, "Share slides"));
        } catch (Exception e) {
            // no app can take them; they're still in the gallery
        }
    }

    /* ---------------- lifecycle ---------------- */

    @Override
    protected void onStop() {
        super.onStop();
        final ArrayList<Photo> list = photos;
        new Thread(() -> st.saveMinis(list), "save").start();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (obs != null) getContentResolver().unregisterContentObserver(obs);
        mv.shutdown();
        pv.shutdown();
    }
}
