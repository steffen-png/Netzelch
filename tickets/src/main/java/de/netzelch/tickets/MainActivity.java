package de.netzelch.tickets;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Liste der gespeicherten Tickets. Neue Tickets kommen über „Ticket hinzufügen“
 * oder über „Teilen → Tickets“ aus anderen Apps. Eine Woche nach der Veranstaltung
 * verschwinden sie von selbst.
 */
public class MainActivity extends Activity {

    private static final String RELEASE =
            "https://github.com/steffen-png/Netzelch/releases/download/tickets/";
    private static final int PICK = 1;
    private static final DateTimeFormatter EDIT_DATE =
            DateTimeFormatter.ofPattern("EEEE, d. MMMM yyyy", Locale.GERMANY);

    private TicketStore store;
    private LinearLayout list;
    private TextView settings;
    private int latestVersion = -1;
    private boolean importing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new TicketStore(this);
        store.removeOrphans();
        // Einmalig: früher einzeln gespeicherte Tickets derselben Veranstaltung zusammenfassen.
        android.content.SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        if (!prefs.getBoolean("mergedSameDay", false)) {
            int merged = store.mergeExisting();
            prefs.edit().putBoolean("mergedSameDay", true).apply();
            if (merged > 0) {
                toast(merged == 1 ? "Zwei Tickets derselben Veranstaltung wurden zusammengefasst."
                        : merged + " Tickets wurden mit anderen derselben Veranstaltung zusammengefasst.");
            }
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), dp(8), 0, dp(12));
        TextView title = Ui.text(this, "Tickets", 30, true, Color.WHITE);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        settings = Ui.text(this, "⚙", 26, false, Color.WHITE);
        settings.setGravity(Gravity.CENTER);
        settings.setPadding(dp(12), dp(4), dp(12), dp(4));
        settings.setOnClickListener(v -> showSettings());
        header.addView(settings);
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        Button add = Ui.button(this, "+  Ticket hinzufügen", Ui.ACCENT, Ui.BG);
        add.setOnClickListener(v -> pick());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(58));
        lp.topMargin = dp(12);
        root.addView(add, lp);

        setContentView(root);
        Ui.edgeToEdge(this, root, dp(16));

        // Nach dem Drehen o. Ä. nicht noch einmal importieren.
        if (savedInstanceState == null) handleIntent(getIntent());
        checkForUpdate(false);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        int removed = store.removeExpired();
        if (removed > 0) {
            toast(removed == 1 ? "Ein abgelaufenes Ticket wurde entfernt."
                    : removed + " abgelaufene Tickets wurden entfernt.");
        }
        refresh();
    }

    // ---------------------------------------------------------------- Liste

    private void refresh() {
        list.removeAllViews();
        List<Ticket> tickets = store.load();
        if (tickets.isEmpty()) {
            TextView empty = Ui.text(this, "Noch keine Tickets.", 20, true, Color.WHITE);
            empty.setPadding(dp(4), dp(24), dp(4), dp(8));
            list.addView(empty);
            TextView how = Ui.text(this,
                    "Tippe unten auf „Ticket hinzufügen“ und wähle ein PDF, ein Wallet-Ticket "
                            + "(.pkpass, .espass), einen Screenshot oder ein Foto des Tickets.\n\n"
                            + "Oder in Mail, Browser oder Galerie auf „Teilen“ tippen und „Tickets“ wählen.\n\n"
                            + "Die App findet den QR-Code automatisch. Alles bleibt auf dem Handy und "
                            + "funktioniert ohne Internet.\n\n"
                            + "Eine Woche nach der Veranstaltung verschwindet das Ticket von selbst.",
                    16, false, Ui.SOFT);
            how.setPadding(dp(4), 0, dp(4), 0);
            how.setLineSpacing(0, 1.15f);
            list.addView(how);
            return;
        }
        // Anstehende oben (nach Datum), Vergangenes darunter (das Jüngste zuerst), abgeblendet.
        LocalDateTime now = LocalDateTime.now();
        List<Ticket> over = new ArrayList<>();
        for (Ticket t : tickets) {
            if (t.isOver(now)) over.add(0, t);
            else list.addView(card(t));
        }
        if (over.isEmpty()) return;
        TextView heading = Ui.text(this, "VORBEI", 13, true, Ui.MUTED);
        heading.setLetterSpacing(0.08f);
        heading.setPadding(dp(4), dp(list.getChildCount() > 0 ? 14 : 4), 0, dp(8));
        list.addView(heading);
        for (Ticket t : over) {
            View c = card(t);
            c.setAlpha(0.6f);
            list.addView(c);
        }
    }

    private View card(Ticket t) {
        boolean current = Ui.isCurrent(t);
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(12), dp(14), dp(12));
        GradientDrawable bg = Ui.round(Ui.CARD, dp(16));
        if (current) bg.setStroke(dp(2), Ui.TODAY);
        card.setBackground(bg);

        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
        thumb.setBackground(Ui.round(Color.WHITE, dp(10)));
        thumb.setPadding(dp(5), dp(5), dp(5), dp(5));
        Bitmap b = t.thumb.isEmpty() ? null
                : BitmapFactory.decodeFile(new File(store.dir(t.id), t.thumb).getPath());
        if (b != null) thumb.setImageBitmap(b);
        card.addView(thumb, new LinearLayout.LayoutParams(dp(68), dp(68)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(14), 0, 0, 0);
        TextView when = Ui.text(this, Ui.relative(t).toUpperCase(Locale.GERMANY), 12, true,
                current ? Ui.TODAY : Ui.ACCENT);
        when.setLetterSpacing(0.06f);
        texts.addView(when);
        TextView name = Ui.text(this, t.title.isEmpty() ? "Ticket" : t.title, 18, true, Color.WHITE);
        name.setMaxLines(2);
        texts.addView(name);
        texts.addView(Ui.text(this, Ui.dateLine(t), 14, false, Ui.SOFT));
        String info = t.codes.isEmpty() ? "Ohne erkannten Code"
                : t.codes.size() == 1 ? Codes.label(t.codes.get(0).format)
                : t.codes.size() + " Codes";
        if (t.pages.size() > 1) info += " · " + t.pages.size() + " Seiten";
        texts.addView(Ui.text(this, info, 12, false, Ui.MUTED));
        card.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        card.addView(Ui.text(this, "›", 30, false, Ui.MUTED));

        card.setOnClickListener(v -> startActivity(
                new Intent(this, TicketActivity.class).putExtra(TicketActivity.EXTRA_ID, t.id)));
        card.setOnLongClickListener(v -> {
            showOptions(t);
            return true;
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    private void showOptions(Ticket t) {
        new AlertDialog.Builder(this)
                .setTitle(t.title.isEmpty() ? "Ticket" : t.title)
                .setItems(new String[]{"Bearbeiten", "Löschen"}, (d, which) -> {
                    if (which == 0) {
                        Ticket fresh = store.get(t.id);
                        if (fresh != null) showEditor(fresh, false);
                    } else {
                        confirmDelete(t);
                    }
                })
                .show();
    }

    private void confirmDelete(Ticket t) {
        new AlertDialog.Builder(this)
                .setTitle("Ticket löschen?")
                .setMessage("„" + (t.title.isEmpty() ? "Ticket" : t.title) + "“ wird vom Handy entfernt.")
                .setPositiveButton("Löschen", (d, w) -> {
                    try {
                        store.delete(t.id);
                    } catch (IOException e) {
                        toast("Löschen fehlgeschlagen.");
                    }
                    refresh();
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    // ---------------------------------------------------------------- Import

    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf", "image/*",
                        "application/vnd.apple.pkpass", "application/vnd.apple.pkpasses",
                        "application/octet-stream", "application/zip"})
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, PICK);
        } catch (RuntimeException e) {
            toast("Keine Dateiauswahl auf diesem Gerät gefunden.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK || resultCode != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) uris.add(u);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        startImport(uris);
    }

    @SuppressWarnings("deprecation")
    private void handleIntent(Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        List<Uri> uris = new ArrayList<>();
        switch (intent.getAction()) {
            case Intent.ACTION_SEND: {
                Uri u = Build.VERSION.SDK_INT >= 33
                        ? intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
                        : intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (u != null) uris.add(u);
                break;
            }
            case Intent.ACTION_SEND_MULTIPLE: {
                ArrayList<Uri> list = Build.VERSION.SDK_INT >= 33
                        ? intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri.class)
                        : intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (list != null) uris.addAll(list);
                break;
            }
            case Intent.ACTION_VIEW:
                if (intent.getData() != null) uris.add(intent.getData());
                break;
            default:
                return;
        }
        if (uris.isEmpty()) {
            toast("Keine Datei erhalten.");
            return;
        }
        startImport(uris);
    }

    private void startImport(List<Uri> uris) {
        if (uris.isEmpty() || importing) return;
        importing = true;

        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(24), dp(24), dp(24), dp(24));
        box.addView(new ProgressBar(this));
        TextView status = Ui.text(this, "Ticket wird gelesen …", 16, false, Ui.SOFT);
        status.setPadding(dp(16), 0, 0, 0);
        box.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        AlertDialog progress = new AlertDialog.Builder(this).setView(box).setCancelable(false).show();

        Ticket ticket = new Ticket();
        ticket.id = UUID.randomUUID().toString();
        ticket.created = System.currentTimeMillis();
        File dir = store.dir(ticket.id);

        new Thread(() -> {
            String error = null;
            try {
                Importer.run(getApplicationContext(), uris, ticket, dir,
                        msg -> runOnUiThread(() -> status.setText(msg)));
            } catch (IOException e) {
                error = e.getMessage();
            } catch (OutOfMemoryError e) {
                error = "Die Datei ist zu groß.";
            } catch (RuntimeException e) {
                error = "Die Datei konnte nicht gelesen werden.";
            }
            String finalError = error;
            runOnUiThread(() -> {
                importing = false;
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                if (finalError != null) {
                    TicketStore.deleteRecursive(dir);
                    new AlertDialog.Builder(this)
                            .setTitle("Import fehlgeschlagen")
                            .setMessage(finalError.isEmpty()
                                    ? "Die Datei konnte nicht gelesen werden." : finalError)
                            .setPositiveButton("OK", null)
                            .show();
                } else {
                    showEditor(ticket, true);
                }
            });
        }).start();
    }

    // ---------------------------------------------------------------- Bearbeiten

    /** Name und Datum festlegen. Neue Tickets werden erst hier gespeichert. */
    private void showEditor(Ticket t, boolean isNew) {
        final LocalDate[] date = {t.date};
        final LocalDate[] end = {t.endDate};
        final String[] time = {t.time};

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(4));

        if (isNew) {
            String found;
            int color;
            if (t.codes.isEmpty()) {
                found = "Kein Code erkannt – es wird das ganze Ticket angezeigt.";
                color = Ui.ACCENT;
            } else {
                found = "✓ " + (t.codes.size() == 1 ? Codes.label(t.codes.get(0).format) + " erkannt"
                        : t.codes.size() + " Codes erkannt");
                color = Ui.TODAY;
            }
            if (t.pages.size() > 1) found += "  ·  " + t.pages.size() + " Seiten";
            TextView info = Ui.text(this, found, 14, true, color);
            info.setPadding(0, 0, 0, t.dateDetected ? dp(4) : dp(12));
            box.addView(info);
            if (t.dateDetected) {
                TextView dateInfo = Ui.text(this, "✓ Datum aus dem Ticket gelesen – bitte kurz prüfen",
                        14, true, Ui.TODAY);
                dateInfo.setPadding(0, 0, 0, dp(12));
                box.addView(dateInfo);
            }
        }

        box.addView(label("Veranstaltung"));
        EditText name = new EditText(this);
        name.setText(t.title);
        name.setHint("z. B. Konzert, Spiel, Zugfahrt");
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setSelectAllOnFocus(isNew);
        box.addView(name);

        box.addView(label("Datum"));
        Button dateBtn = pickerButton();
        box.addView(dateBtn);

        box.addView(label("Beginn (optional)"));
        Button timeBtn = pickerButton();
        box.addView(timeBtn);

        CheckBox multi = new CheckBox(this);
        multi.setText("Mehrere Tage (z. B. Festival)");
        multi.setChecked(end[0] != null);
        multi.setPadding(0, dp(8), 0, dp(8));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-2, -2);
        mlp.topMargin = dp(10);
        box.addView(multi, mlp);

        TextView endLabel = label("Letzter Tag");
        Button endBtn = pickerButton();
        box.addView(endLabel);
        box.addView(endBtn);

        TextView note = Ui.text(this, "", 13, false, Ui.MUTED);
        note.setPadding(0, dp(14), 0, 0);
        box.addView(note);

        Runnable update = () -> {
            dateBtn.setText(date[0] == null ? "Datum wählen" : EDIT_DATE.format(date[0]));
            timeBtn.setText(time[0].isEmpty() ? "Keine Uhrzeit" : time[0] + " Uhr");
            endLabel.setVisibility(multi.isChecked() ? View.VISIBLE : View.GONE);
            endBtn.setVisibility(multi.isChecked() ? View.VISIBLE : View.GONE);
            endBtn.setText(end[0] == null ? "Datum wählen" : EDIT_DATE.format(end[0]));
            LocalDate last = multi.isChecked() && end[0] != null ? end[0] : date[0];
            note.setText(last == null
                    ? "Das Ticket wird eine Woche nach der Veranstaltung automatisch gelöscht."
                    : "Das Ticket wird automatisch am "
                    + EDIT_DATE.format(last.plusDays(Ticket.KEEP_DAYS)) + " gelöscht.");
        };
        update.run();

        Runnable pickDate = () -> pickDate(date[0], d -> {
            date[0] = d;
            if (end[0] != null && end[0].isBefore(d)) end[0] = null;
            update.run();
        });
        dateBtn.setOnClickListener(v -> pickDate.run());
        endBtn.setOnClickListener(v -> pickDate(end[0] != null ? end[0] : date[0], d -> {
            end[0] = d;
            update.run();
        }));
        timeBtn.setOnClickListener(v -> {
            int h = 20, m = 0;
            if (!time[0].isEmpty()) {
                h = Integer.parseInt(time[0].substring(0, 2));
                m = Integer.parseInt(time[0].substring(3, 5));
            }
            TimePickerDialog tp = new TimePickerDialog(this, (view, hh, mm) -> {
                time[0] = String.format(Locale.GERMANY, "%02d:%02d", hh, mm);
                update.run();
            }, h, m, true);
            tp.setButton(TimePickerDialog.BUTTON_NEUTRAL, "Keine Uhrzeit", (d, w) -> {
                time[0] = "";
                update.run();
            });
            tp.show();
        });
        multi.setOnCheckedChangeListener((c, checked) -> {
            if (!checked) end[0] = null;
            update.run();
        });

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(isNew ? "Neues Ticket" : "Ticket bearbeiten")
                .setView(scroll)
                .setCancelable(false)
                .setPositiveButton("Speichern", null)
                .setNegativeButton("Abbrechen", (d, w) -> {
                    if (isNew) TicketStore.deleteRecursive(store.dir(t.id));
                })
                .show();

        // Eigener Klick-Handler, damit der Dialog bei fehlendem Datum offen bleibt.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (date[0] == null) {
                toast("Bitte das Datum der Veranstaltung wählen.");
                pickDate.run();
                return;
            }
            if (multi.isChecked() && end[0] == null) {
                toast("Bitte den letzten Tag wählen.");
                return;
            }
            t.title = name.getText().toString().trim();
            t.date = date[0];
            t.endDate = multi.isChecked() && end[0] != null && end[0].isAfter(date[0]) ? end[0] : null;
            t.time = time[0];
            if (t.isExpired(LocalDateTime.now())) {
                toast("Dieses Datum ist schon vorbei.");
                return;
            }
            dialog.dismiss();
            saveOrMerge(t, isNew);
        });

        // Ohne Datum gleich den Kalender öffnen: das ist meist der einzige nötige Schritt.
        if (isNew && date[0] == null) pickDate.run();
    }

    /**
     * Speichert das Ticket. Gibt es am selben Tag schon eines zur selben Veranstaltung, wird das
     * neue dort angehängt (wie ein Gruppenticket). Heißt es anders, entscheidet der Nutzer.
     */
    private void saveOrMerge(Ticket t, boolean isNew) {
        List<Ticket> sameDay = store.sameDay(t);
        for (Ticket other : sameDay) {
            if (TicketStore.sameEvent(other.title, t.title)) {
                mergeInto(other, t);
                return;
            }
        }
        if (sameDay.isEmpty()) {
            save(t, isNew);
            return;
        }
        String[] items = new String[sameDay.size() + 1];
        for (int i = 0; i < sameDay.size(); i++) {
            String name = sameDay.get(i).title.isEmpty() ? "Ticket" : sameDay.get(i).title;
            items[i] = "Zu „" + name + "“ hinzufügen";
        }
        items[sameDay.size()] = "Als eigenes Ticket speichern";
        new AlertDialog.Builder(this)
                .setTitle("Am selben Tag gibt es schon ein Ticket")
                .setItems(items, (d, which) -> {
                    if (which < sameDay.size()) mergeInto(sameDay.get(which), t);
                    else save(t, isNew);
                })
                .setCancelable(false)
                .show();
    }

    private void save(Ticket t, boolean isNew) {
        try {
            store.put(t);
        } catch (IOException e) {
            toast("Speichern fehlgeschlagen.");
            return;
        }
        refresh();
        if (isNew) toast("Ticket gespeichert.");
    }

    private void mergeInto(Ticket target, Ticket source) {
        TicketStore.MergeResult r;
        try {
            r = store.merge(target, source);
        } catch (IOException e) {
            toast("Zusammenfassen fehlgeschlagen, das Ticket wurde einzeln gespeichert.");
            save(source, false);
            return;
        }
        refresh();
        String name = target.title.isEmpty() ? "Ticket" : target.title;
        if (r.nothingNew) {
            toast("Dieses Ticket ist schon unter „" + name + "“ gespeichert.");
        } else if (target.codes.size() > 1) {
            toast("Zu „" + name + "“ hinzugefügt – jetzt " + target.codes.size() + " Codes.");
        } else {
            toast("Zu „" + name + "“ hinzugefügt.");
        }
    }

    private interface DateCallback {
        void onDate(LocalDate d);
    }

    private void pickDate(LocalDate initial, DateCallback cb) {
        LocalDate d = initial != null ? initial : LocalDate.now();
        DatePickerDialog dp = new DatePickerDialog(this,
                (view, y, m, day) -> cb.onDate(LocalDate.of(y, m + 1, day)),
                d.getYear(), d.getMonthValue() - 1, d.getDayOfMonth());
        // Vergangene Tage erlauben, solange das Ticket noch aufbewahrt würde.
        dp.getDatePicker().setMinDate(System.currentTimeMillis() - (Ticket.KEEP_DAYS + 1L) * 24 * 3600 * 1000);
        dp.show();
    }

    private TextView label(String s) {
        TextView t = Ui.text(this, s, 13, true, Ui.MUTED);
        t.setPadding(0, dp(10), 0, dp(2));
        return t;
    }

    private Button pickerButton() {
        Button b = Ui.button(this, "", Ui.CARD, Color.WHITE);
        b.setTextSize(16);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        GradientDrawable bg = Ui.round(Ui.CARD, dp(10));
        bg.setStroke(dp(1), Ui.LINE);
        b.setBackground(bg);
        return b;
    }

    // ---------------------------------------------------------------- Einstellungen / Update

    private void showSettings() {
        String status;
        boolean available = latestVersion > versionCode();
        if (latestVersion < 0) status = "Update-Server nicht erreichbar.";
        else if (available) status = "Neue Version 1." + latestVersion + " verfügbar!";
        else status = "Die App ist aktuell.";

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("Tickets " + versionName())
                .setMessage(status + "\n\n"
                        + "Tickets werden nur auf diesem Handy gespeichert und funktionieren ohne Internet.\n\n"
                        + "Nach der Veranstaltung rutscht ein Ticket nach unten unter „Vorbei“ und wird "
                        + Ticket.KEEP_DAYS + " Tage später automatisch gelöscht.\n\n"
                        + "Ticket lange drücken: bearbeiten oder löschen.")
                .setNegativeButton("Schließen", null)
                .setNeutralButton("Nach Updates suchen", (d, w) -> checkForUpdate(true));
        if (available) {
            // Android erlaubt Apps außerhalb eines Stores kein Selbst-Update, daher lädt der Browser.
            b.setPositiveButton("Update laden", (d, w) ->
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(RELEASE + "Tickets.apk"))));
        }
        b.show();
    }

    private void checkForUpdate(boolean showResult) {
        new Thread(() -> {
            int latest = -1;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASE + "version.txt").openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(10000);
                c.setUseCaches(false);
                try (BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
                    latest = Integer.parseInt(in.readLine().trim());
                } finally {
                    c.disconnect();
                }
            } catch (Exception ignored) {
                // Ohne Internet läuft die App normal weiter.
            }
            int result = latest;
            runOnUiThread(() -> {
                if (result >= 0) latestVersion = result;
                boolean available = latestVersion > versionCode();
                settings.setText(available ? "⚙●" : "⚙");
                settings.setTextColor(available ? Ui.ACCENT : Color.WHITE);
                if (showResult && !isFinishing()) showSettings();
            });
        }).start();
    }

    @SuppressWarnings("deprecation")
    private long versionCode() {
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
