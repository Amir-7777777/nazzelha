package com.amir.nazzelha;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import com.yausername.youtubedl_android.mapper.VideoFormat;
import com.yausername.youtubedl_android.mapper.VideoInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final String TAG = "Nazzelha";
    private static final String PROCESS_ID = "nazzelha_download";
    private static final String PREFS = "nazzelha_prefs";
    private static final String KEY_HISTORY = "history";
    private static final String KEY_AUDIO_Q = "audio_quality";

    private final ExecutorService io = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private EditText urlInput;
    private TextView platformChip;
    private TextView engineStatus;
    private Button fetchBtn;
    private LinearLayout infoCard;
    private ImageView thumbView;
    private TextView videoTitle;
    private TextView videoMeta;
    private LinearLayout qualityContainer;
    private LinearLayout progressCard;
    private TextView progressTitle;
    private ProgressBar progressBar;
    private TextView progressText;
    private LinearLayout emptyState;
    private LinearLayout historyContainer;
    private TextView historyEmpty;

    private volatile boolean engineReady = false;
    private volatile boolean downloading = false;
    private String currentUrl = "";
    private VideoInfo currentInfo = null;
    private int audioQuality = 192;

    private long lastProgressTime = 0;
    private float lastProgress = 0f;
    private long currentTotalBytes = 0;

    // ---------- دورة الحياة ----------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        bindViews();
        audioQuality = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_AUDIO_Q, 192);
        refreshAudioButtons();
        renderHistory();
        initEngine();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void bindViews() {
        urlInput = findViewById(R.id.urlInput);
        platformChip = findViewById(R.id.platformChip);
        engineStatus = findViewById(R.id.engineStatus);
        fetchBtn = findViewById(R.id.fetchBtn);
        infoCard = findViewById(R.id.infoCard);
        thumbView = findViewById(R.id.thumbView);
        videoTitle = findViewById(R.id.videoTitle);
        videoMeta = findViewById(R.id.videoMeta);
        qualityContainer = findViewById(R.id.qualityContainer);
        progressCard = findViewById(R.id.progressCard);
        progressTitle = findViewById(R.id.progressTitle);
        progressBar = findViewById(R.id.progressBar);
        progressText = findViewById(R.id.progressText);
        emptyState = findViewById(R.id.emptyState);
        historyContainer = findViewById(R.id.historyContainer);
        historyEmpty = findViewById(R.id.historyEmpty);

        urlInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { updatePlatformChip(s.toString()); }
            public void afterTextChanged(Editable s) { }
        });

        findViewById(R.id.pasteBtn).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pasteFromClipboard(); }
        });
        fetchBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { fetchInfo(); }
        });
        findViewById(R.id.cancelBtn).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { cancelDownload(); }
        });
        findViewById(R.id.audio128).setOnClickListener(audioClick(128));
        findViewById(R.id.audio192).setOnClickListener(audioClick(192));
        findViewById(R.id.audio320).setOnClickListener(audioClick(320));
    }

    private View.OnClickListener audioClick(final int q) {
        return new View.OnClickListener() {
            public void onClick(View v) {
                audioQuality = q;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_AUDIO_Q, q).apply();
                refreshAudioButtons();
                toast("جودة الصوت بقت " + q + " kbps");
            }
        };
    }

    private void refreshAudioButtons() {
        setAudioBtn(R.id.audio128, 128);
        setAudioBtn(R.id.audio192, 192);
        setAudioBtn(R.id.audio320, 320);
    }

    private void setAudioBtn(int id, int q) {
        Button b = findViewById(id);
        if (audioQuality == q) {
            b.setBackgroundResource(R.drawable.btn_gradient);
            b.setTextColor(Color.WHITE);
        } else {
            b.setBackgroundResource(R.drawable.btn_ghost);
            b.setTextColor(Color.parseColor("#F4F6FF"));
        }
    }

    // ---------- المحرك ----------

    private void initEngine() {
        io.execute(new Runnable() {
            public void run() {
                try {
                    YoutubeDL.INSTANCE.init(getApplicationContext());
                    FFmpeg.INSTANCE.init(getApplicationContext());
                    engineReady = true;
                    ui.post(new Runnable() {
                        public void run() { engineStatus.setText("✅ المحرك جاهز"); }
                    });
                    // تحديث yt-dlp في الخلفية عشان المواقع الجديدة تشتغل
                    try {
                        YoutubeDL.INSTANCE.updateYoutubeDL(
                                getApplicationContext(),
                                com.yausername.youtubedl_android.YoutubeDL.UpdateChannel.STABLE.INSTANCE);
                    } catch (Exception e) {
                        Log.w(TAG, "update failed", e);
                    }
                } catch (final Exception e) {
                    Log.e(TAG, "init failed", e);
                    ui.post(new Runnable() {
                        public void run() {
                            engineStatus.setText("⚠️ المحرك ما اشتغلش، اقفل وافتح التطبيق");
                        }
                    });
                }
            }
        });
    }

    // ---------- استقبال الروابط ----------

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String shared = null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            shared = intent.getStringExtra(Intent.EXTRA_TEXT);
        } else if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            shared = intent.getData().toString();
        }
        if (shared != null) {
            String url = extractUrl(shared);
            if (url != null) {
                urlInput.setText(url);
                toast("وصل الرابط، دوس «اجلب الجودات»");
            }
        }
    }

    private String extractUrl(String text) {
        if (text == null) return null;
        Matcher m = Pattern.compile("https?://\\S+").matcher(text);
        return m.find() ? m.group() : null;
    }

    private void pasteFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence t = clip.getItemAt(0).coerceToText(this);
                if (t != null) {
                    String url = extractUrl(t.toString());
                    urlInput.setText(url != null ? url : t.toString().trim());
                    return;
                }
            }
        }
        toast("الحافظة فاضية، انسخ رابط الأول");
    }

    // ---------- التعرف على المنصة ----------

    private static class Platform {
        final String name; final String emoji; final int color;
        Platform(String n, String e, String c) { name = n; emoji = e; color = Color.parseColor(c); }
    }

    private Platform detectPlatform(String url) {
        String u = url == null ? "" : url.toLowerCase(Locale.US);
        if (u.contains("youtube.com") || u.contains("youtu.be")) return new Platform("يوتيوب", "▶️", "#FF0033");
        if (u.contains("facebook.com") || u.contains("fb.watch") || u.contains("fb.com")) return new Platform("فيسبوك", "📘", "#1877F2");
        if (u.contains("tiktok.com")) return new Platform("تيك توك", "🎵", "#FE2C55");
        if (u.contains("instagram.com")) return new Platform("إنستجرام", "📸", "#E1306C");
        if (u.contains("twitter.com") || u.contains("x.com")) return new Platform("إكس / تويتر", "🐦", "#1DA1F2");
        if (u.contains("snapchat.com")) return new Platform("سناب شات", "👻", "#B8A600");
        if (u.contains("reddit.com")) return new Platform("ريديت", "🤖", "#FF4500");
        if (u.contains("vimeo.com")) return new Platform("فيميو", "🎬", "#17B3E8");
        if (u.contains("dailymotion.com")) return new Platform("ديلي موشن", "📺", "#0A0A0A");
        if (u.contains("soundcloud.com")) return new Platform("ساوند كلاود", "🎧", "#FF5500");
        if (u.contains("twitch.tv")) return new Platform("تويتش", "🎮", "#9146FF");
        if (u.contains("pinterest.")) return new Platform("بينترست", "📌", "#E60023");
        if (u.contains("telegram") || u.contains("t.me")) return new Platform("تليجرام", "✈️", "#229ED9");
        if (u.contains("whatsapp")) return new Platform("واتساب", "💬", "#25D366");
        return new Platform("أي موقع", "🌐", "#6366F1");
    }

    private void updatePlatformChip(String url) {
        Platform p = detectPlatform(url);
        platformChip.setText(p.emoji + " " + p.name);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(999));
        bg.setColor(p.color);
        platformChip.setBackground(bg);
        platformChip.setTextColor(Color.WHITE);
    }

    // ---------- جلب المعلومات والجودات ----------

    private void fetchInfo() {
        String url = extractUrl(urlInput.getText().toString());
        if (url == null) { toast("حط رابط صحيح الأول يا بطل"); return; }
        if (!engineReady) { toast("استنى ثواني، المحرك بيجهز…"); return; }
        currentUrl = url;
        fetchBtn.setEnabled(false);
        fetchBtn.setText("جاري الجلب… ⏳");
        io.execute(new Runnable() {
            public void run() {
                try {
                    YoutubeDLRequest req = new YoutubeDLRequest(currentUrl);
                    req.addOption("--no-playlist");
                    final VideoInfo info = YoutubeDL.INSTANCE.getInfo(req);
                    ui.post(new Runnable() {
                        public void run() {
                            fetchBtn.setEnabled(true);
                            fetchBtn.setText("اجلب الجودات ✨");
                            showInfo(info);
                        }
                    });
                } catch (final Exception e) {
                    Log.e(TAG, "getInfo failed", e);
                    ui.post(new Runnable() {
                        public void run() {
                            fetchBtn.setEnabled(true);
                            fetchBtn.setText("اجلب الجودات ✨");
                            showError(friendlyError(e));
                        }
                    });
                }
            }
        });
    }

    private void showInfo(VideoInfo info) {
        currentInfo = info;
        emptyState.setVisibility(View.GONE);
        infoCard.setVisibility(View.VISIBLE);
        String title = info.getTitle() != null ? info.getTitle() : "من غير عنوان";
        videoTitle.setText(title);
        StringBuilder meta = new StringBuilder();
        Platform p = detectPlatform(currentUrl);
        meta.append(p.emoji).append(" ").append(p.name);
        if (info.getUploader() != null) meta.append("  •  ").append(info.getUploader());
        if (info.getDuration() > 0) meta.append("  •  ⏱ ").append(formatDuration(info.getDuration()));
        videoMeta.setText(meta.toString());
        loadThumbnail(info.getThumbnail());
        buildQualityButtons(info);
    }

    private void loadThumbnail(final String thumbUrl) {
        thumbView.setImageDrawable(null);
        if (thumbUrl == null || thumbUrl.isEmpty()) return;
        io.execute(new Runnable() {
            public void run() {
                try {
                    HttpURLConnection conn = (HttpURLConnection) new URL(thumbUrl).openConnection();
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(10000);
                    InputStream in = conn.getInputStream();
                    final Bitmap bmp = BitmapFactory.decodeStream(in);
                    in.close();
                    if (bmp != null) {
                        ui.post(new Runnable() {
                            public void run() { thumbView.setImageBitmap(bmp); }
                        });
                    }
                } catch (Exception e) {
                    Log.w(TAG, "thumb failed", e);
                }
            }
        });
    }

    private void buildQualityButtons(VideoInfo info) {
        qualityContainer.removeAllViews();

        // أفضل جودة
        addQualityButton("🏆 أفضل جودة", "أعلى دقة متاحة + صوت", "bv*+ba/b", false, 0);
        // صوت بس
        addQualityButton("🎵 صوت بس MP3", audioQuality + " kbps", null, true, 0);

        // جودات حقيقية من الفورمات
        TreeMap<Integer, Long> byHeight = new TreeMap<Integer, Long>(Collections.reverseOrder());
        long bestAudioSize = 0;
        List<VideoFormat> formats = info.getFormats();
        if (formats != null) {
            for (VideoFormat f : formats) {
                boolean hasVideo = f.getVcodec() != null && !"none".equals(f.getVcodec());
                boolean hasAudio = f.getAcodec() != null && !"none".equals(f.getAcodec());
                long size = f.getFileSize() > 0 ? f.getFileSize() : f.getFileSizeApproximate();
                if (!hasVideo && hasAudio && size > bestAudioSize) bestAudioSize = size;
                if (hasVideo && f.getHeight() > 0) {
                    Long cur = byHeight.get(f.getHeight());
                    if (cur == null || size > cur) byHeight.put(f.getHeight(), size);
                }
            }
        }
        if (byHeight.isEmpty() && info.getHeight() > 0) {
            byHeight.put(info.getHeight(), info.getFileSize());
        }
        for (java.util.Map.Entry<Integer, Long> e : byHeight.entrySet()) {
            int h = e.getKey();
            long approx = e.getValue() + bestAudioSize;
            String label = qualityLabel(h);
            String sub = approx > 0 ? "≈ " + formatSize(approx) : "حجم غير معروف";
            String selector = "bv*[height<=" + h + "]+ba/b[height<=" + h + "]/b";
            addQualityButton(label, sub, selector, false, approx);
        }
        if (byHeight.isEmpty()) {
            addQualityButton("⬇ تنزيل مباشر", "بالجودة المتاحة", "b", false, 0);
        }
    }

    private String qualityLabel(int h) {
        if (h >= 2160) return "🌟 " + h + "p — 4K";
        if (h >= 1440) return "🌟 " + h + "p — 2K";
        if (h >= 1080) return "🔥 " + h + "p — Full HD";
        if (h >= 720) return "✨ " + h + "p — HD";
        if (h >= 480) return "📱 " + h + "p";
        return "💾 " + h + "p — موفر";
    }

    private void addQualityButton(final String label, String sub, final String selector,
                                  final boolean audioOnly, final long approxBytes) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.quality_bg);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(Color.parseColor("#F4F6FF"));
        t.setTextSize(17);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);

        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextColor(Color.parseColor("#A8B2D8"));
        s.setTextSize(13);
        texts.addView(s);

        TextView dl = new TextView(this);
        dl.setText("⬇");
        dl.setTextSize(22);
        dl.setTextColor(Color.parseColor("#22D3EE"));

        row.addView(texts);
        row.addView(dl);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startDownload(label, selector, audioOnly, approxBytes);
            }
        });
        qualityContainer.addView(row);
    }

    // ---------- التنزيل ----------

    private void startDownload(final String qualityLabel, final String selector,
                               final boolean audioOnly, long approxBytes) {
        if (downloading) { toast("فيه تنزيل شغال، استناه يخلص أو الغيه"); return; }
        if (!engineReady) { toast("المحرك لسه بيجهز…"); return; }
        downloading = true;
        currentTotalBytes = approxBytes;
        lastProgress = 0f;
        lastProgressTime = System.currentTimeMillis();

        progressCard.setVisibility(View.VISIBLE);
        progressTitle.setText("جاري تنزيل: " + qualityLabel);
        progressBar.setProgress(0);
        progressText.setText("بنبدأ…");

        final File outDir = new File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Nazzelha");
        if (!outDir.exists()) outDir.mkdirs();
        final long startedAt = System.currentTimeMillis();

        io.execute(new Runnable() {
            public void run() {
                try {
                    YoutubeDLRequest req = new YoutubeDLRequest(currentUrl);
                    req.addOption("--no-playlist");
                    req.addOption("--no-mtime");
                    req.addOption("--restrict-filenames");
                    req.addOption("-o", new File(outDir, "%(title).150B [%(id)s].%(ext)s").getAbsolutePath());
                    if (audioOnly) {
                        req.addOption("-f", "ba/b");
                        req.addOption("-x");
                        req.addOption("--audio-format", "mp3");
                        req.addOption("--audio-quality", audioQuality + "K");
                    } else {
                        req.addOption("-f", selector);
                        req.addOption("--merge-output-format", "mp4");
                    }
                    YoutubeDL.INSTANCE.execute(req, PROCESS_ID,
                            new kotlin.jvm.functions.Function3<Float, Long, String, kotlin.Unit>() {
                        public kotlin.Unit invoke(final Float progress, final Long etaInSeconds, String line) {
                            ui.post(new Runnable() {
                                public void run() {
                                    updateProgress(progress == null ? 0f : progress,
                                            etaInSeconds == null ? 0L : etaInSeconds);
                                }
                            });
                            return kotlin.Unit.INSTANCE;
                        }
                    });

                    File downloaded = newestFileSince(outDir, startedAt);
                    if (downloaded == null) throw new Exception("الملف ما اتلقاش بعد التنزيل");
                    final Uri savedUri = saveToDownloads(downloaded);
                    final String fileName = downloaded.getName();
                    ui.post(new Runnable() {
                        public void run() {
                            downloading = false;
                            progressBar.setProgress(100);
                            progressText.setText("خلص ✅ اتحفظ في التنزيلات / Nazzelha");
                            addToHistory(fileName, qualityLabel, savedUri);
                            showDoneDialog(fileName, savedUri);
                        }
                    });
                } catch (final Exception e) {
                    Log.e(TAG, "download failed", e);
                    ui.post(new Runnable() {
                        public void run() {
                            downloading = false;
                            progressCard.setVisibility(View.GONE);
                            String msg = e.getMessage() == null ? "" : e.getMessage();
                            if (e.getClass().getSimpleName().contains("Canceled")
                                    || msg.toLowerCase(Locale.US).contains("destroy")
                                    || msg.toLowerCase(Locale.US).contains("cancel")) {
                                toast("اتلغى التنزيل");
                            } else {
                                showError(friendlyError(e));
                            }
                        }
                    });
                }
            }
        });
    }

    private void updateProgress(float progress, long etaInSeconds) {
        int pct = Math.max(0, Math.min(100, Math.round(progress)));
        progressBar.setProgress(pct);
        StringBuilder sb = new StringBuilder();
        sb.append(pct).append("%");
        // سرعة تقريبية من تغير النسبة
        long now = System.currentTimeMillis();
        if (currentTotalBytes > 0 && now - lastProgressTime >= 1000 && progress > lastProgress) {
            double bytesPerSec = (progress - lastProgress) / 100.0 * currentTotalBytes
                    / ((now - lastProgressTime) / 1000.0);
            sb.append("  •  ").append(formatSize((long) bytesPerSec)).append("/ث");
            lastProgress = progress;
            lastProgressTime = now;
        }
        if (etaInSeconds > 0) sb.append("  •  باقي ").append(formatDuration(etaInSeconds));
        if (pct >= 99) sb.append("  •  بنجهز الملف…");
        progressText.setText(sb.toString());
    }

    private void cancelDownload() {
        if (!downloading) return;
        io.execute(new Runnable() {
            public void run() {
                try { YoutubeDL.INSTANCE.destroyProcessById(PROCESS_ID); }
                catch (Exception e) { Log.w(TAG, "cancel", e); }
            }
        });
        toast("جاري الإلغاء…");
    }

    private File newestFileSince(File dir, long since) {
        File[] files = dir.listFiles();
        if (files == null) return null;
        File best = null;
        for (File f : files) {
            if (f.isFile() && f.lastModified() >= since - 5000
                    && !f.getName().endsWith(".part") && !f.getName().endsWith(".ytdl")) {
                if (best == null || f.lastModified() > best.lastModified()) best = f;
            }
        }
        return best;
    }

    /** نسخ الملف لمجلد التنزيلات العام عبر MediaStore عشان يظهر في المعرض ومدير الملفات */
    private Uri saveToDownloads(File src) throws Exception {
        String mime = mimeOf(src.getName());
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, src.getName());
            values.put(MediaStore.Downloads.MIME_TYPE, mime);
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Nazzelha");
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new Exception("ما قدرناش نحفظ في التنزيلات");
            OutputStream out = getContentResolver().openOutputStream(uri);
            copyFile(src, out);
            values.clear();
            values.put(MediaStore.Downloads.IS_PENDING, 0);
            getContentResolver().update(uri, values, null, null);
            return uri;
        } else {
            File destDir = new File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Nazzelha");
            if (!destDir.exists()) destDir.mkdirs();
            File dest = new File(destDir, src.getName());
            copyFile(src, new FileOutputStream(dest));
            return Uri.fromFile(dest);
        }
    }

    private void copyFile(File src, OutputStream out) throws Exception {
        InputStream in = new FileInputStream(src);
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.flush();
        out.close();
    }

    private String mimeOf(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".m4a")) return "audio/mp4";
        if (n.endsWith(".webm")) return "video/webm";
        if (n.endsWith(".mkv")) return "video/x-matroska";
        return "video/mp4";
    }

    private void showDoneDialog(final String fileName, final Uri uri) {
        new AlertDialog.Builder(this)
                .setTitle("خلص التنزيل 🎉")
                .setMessage(fileName + "\n\nاتحفظ في: التنزيلات / Nazzelha")
                .setPositiveButton("افتح", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { openFile(uri, fileName); }
                })
                .setNeutralButton("شارك", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { shareFile(uri, fileName); }
                })
                .setNegativeButton("تمام", null)
                .show();
    }

    private void openFile(Uri uri, String fileName) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, mimeOf(fileName));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Exception e) {
            toast("ما فيش تطبيق يفتح الملف ده");
        }
    }

    private void shareFile(Uri uri, String fileName) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mimeOf(fileName));
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "شارك الملف"));
        } catch (Exception e) {
            toast("المشاركة ما اشتغلتش");
        }
    }

    // ---------- السجل ----------

    private JSONArray loadHistory() {
        String raw = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_HISTORY, "[]");
        try { return new JSONArray(raw); } catch (Exception e) { return new JSONArray(); }
    }

    private void saveHistory(JSONArray arr) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_HISTORY, arr.toString()).apply();
    }

    private void addToHistory(String fileName, String quality, Uri uri) {
        try {
            JSONObject o = new JSONObject();
            o.put("title", currentInfo != null && currentInfo.getTitle() != null
                    ? currentInfo.getTitle() : fileName);
            o.put("file", fileName);
            o.put("platform", detectPlatform(currentUrl).name);
            o.put("quality", quality);
            o.put("date", System.currentTimeMillis());
            o.put("uri", uri == null ? "" : uri.toString());
            JSONArray old = loadHistory();
            JSONArray arr = new JSONArray();
            arr.put(o);
            for (int i = 0; i < old.length() && i < 99; i++) arr.put(old.get(i));
            saveHistory(arr);
            renderHistory();
        } catch (Exception e) {
            Log.w(TAG, "history", e);
        }
    }

    private void renderHistory() {
        historyContainer.removeAllViews();
        JSONArray arr = loadHistory();
        historyEmpty.setVisibility(arr.length() == 0 ? View.VISIBLE : View.GONE);
        SimpleDateFormat fmt = new SimpleDateFormat("d/M/yyyy  h:mm a", Locale.US);
        for (int i = 0; i < arr.length(); i++) {
            try {
                final JSONObject o = arr.getJSONObject(i);
                final int index = i;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setBackgroundResource(R.drawable.quality_bg);
                row.setPadding(dp(16), dp(12), dp(16), dp(12));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(8);
                row.setLayoutParams(lp);

                TextView t = new TextView(this);
                t.setText(o.optString("title"));
                t.setTextColor(Color.parseColor("#F4F6FF"));
                t.setTextSize(15);
                t.setTypeface(Typeface.DEFAULT_BOLD);
                t.setMaxLines(2);
                row.addView(t);

                TextView s = new TextView(this);
                s.setText(o.optString("platform") + "  •  " + o.optString("quality")
                        + "  •  " + fmt.format(new Date(o.optLong("date"))));
                s.setTextColor(Color.parseColor("#A8B2D8"));
                s.setTextSize(13);
                row.addView(s);

                row.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        String u = o.optString("uri");
                        if (u.isEmpty()) { toast("الملف مش موجود في السجل"); return; }
                        openFile(Uri.parse(u), o.optString("file"));
                    }
                });
                row.setOnLongClickListener(new View.OnLongClickListener() {
                    public boolean onLongClick(View v) {
                        confirmDeleteHistory(index, o);
                        return true;
                    }
                });
                historyContainer.addView(row);
            } catch (Exception e) {
                Log.w(TAG, "render history", e);
            }
        }
    }

    private void confirmDeleteHistory(final int index, final JSONObject entry) {
        new AlertDialog.Builder(this)
                .setTitle("امسح من السجل؟")
                .setMessage(entry.optString("title"))
                .setPositiveButton("امسح السجل بس", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        removeHistoryAt(index);
                    }
                })
                .setNeutralButton("امسح السجل والملف", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String u = entry.optString("uri");
                        if (!u.isEmpty()) {
                            try { getContentResolver().delete(Uri.parse(u), null, null); }
                            catch (Exception e) { Log.w(TAG, "delete file", e); }
                        }
                        removeHistoryAt(index);
                    }
                })
                .setNegativeButton("لأ", null)
                .show();
    }

    private void removeHistoryAt(int index) {
        JSONArray old = loadHistory();
        JSONArray arr = new JSONArray();
        for (int i = 0; i < old.length(); i++) {
            if (i != index) {
                try { arr.put(old.get(i)); } catch (Exception ignored) { }
            }
        }
        saveHistory(arr);
        renderHistory();
        toast("اتمسح من السجل");
    }

    // ---------- أخطاء ومساعدات ----------

    private String friendlyError(Exception e) {
        String m = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.US);
        if (m.contains("private")) return "الفيديو ده خاص (Private)، ما ينفعش يتنزل من غير حساب صاحبه.";
        if (m.contains("sign in") || m.contains("login") || m.contains("cookies"))
            return "الموقع طالب تسجيل دخول عشان ينزل المحتوى ده. جرب رابط عام تاني.";
        if (m.contains("unsupported url") || m.contains("no suitable extractor"))
            return "الرابط ده مش مدعوم أو مش رابط فيديو مباشر. اتأكد من الرابط وجرب تاني.";
        if (m.contains("video unavailable") || m.contains("removed") || m.contains("404"))
            return "الفيديو مش موجود أو اتشال من الموقع.";
        if (m.contains("age") && m.contains("restrict"))
            return "الفيديو مقيد بالعمر وطالب تسجيل دخول.";
        if (m.contains("unable to download") || m.contains("network") || m.contains("timed out")
                || m.contains("connection") || m.contains("name or service"))
            return "فيه مشكلة في النت. اتأكد من الاتصال وجرب تاني.";
        if (m.contains("requested format is not available"))
            return "الجودة دي مش متاحة للفيديو ده، جرب جودة تانية.";
        return "حصلت مشكلة أثناء التنزيل. جرب تاني، ولو استمرت جرب رابط أو جودة مختلفة.";
    }

    private void showError(String msg) {
        new AlertDialog.Builder(this)
                .setTitle("معلش 😅")
                .setMessage(msg)
                .setPositiveButton("تمام", null)
                .show();
    }

    private String formatDuration(long sec) {
        long h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb);
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
