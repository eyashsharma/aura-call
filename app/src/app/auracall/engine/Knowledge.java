package app.auracall.engine;

import android.content.Context;
import app.auracall.core.Files2;
import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * What Claude knows about the person before a talk starts: notes that the
 * person opened or wrote in the app, and what Claude chose to remember. Both
 * stay in this app's private storage, and the person can read and delete them.
 */
final class Knowledge {
    static final int NOTES_LIMIT = 20000;
    private static final int MOST_MEMORIES = 150;
    private static final int MEMORY_LIMIT = 300;
    private static final Object LOCK = new Object();

    private final File notes;
    private final File memories;

    Knowledge(Context context) {
        File folder = new File(context.getFilesDir(), "about");
        notes = new File(folder, "notes.txt");
        memories = new File(folder, "memories.json");
    }

    String notes() {
        synchronized (LOCK) {
            try {
                return notes.isFile() ? Files2.read(notes) : "";
            } catch (IOException unreadable) {
                return "";
            }
        }
    }

    void setNotes(String text) throws IOException {
        String clean = text.replace("\r\n", "\n").replace("\uFEFF", "").trim();
        if (clean.length() > NOTES_LIMIT) throw new IOException("These notes are too long. The most is " + NOTES_LIMIT + " letters.");
        if (clean.indexOf('\0') >= 0 || clean.indexOf('\uFFFD') >= 0) throw new IOException("This is not a text file");
        synchronized (LOCK) {
            if (clean.isEmpty()) notes.delete();
            else Files2.write(notes, clean);
        }
    }

    /** Each has an id, a date and a text. Oldest first. */
    JSONArray memories() {
        synchronized (LOCK) {
            try {
                return memories.isFile() ? new JSONArray(Files2.read(memories)) : new JSONArray();
            } catch (IOException unreadable) {
                return new JSONArray();
            } catch (JSONException damaged) {
                return new JSONArray();
            }
        }
    }

    void remember(String text) {
        String line = text.replaceAll("\\s+", " ").trim();
        if (line.isEmpty()) throw new IllegalArgumentException("There is nothing to remember");
        if (line.length() > MEMORY_LIMIT) throw new IllegalArgumentException("Say it in at most " + MEMORY_LIMIT + " letters");
        synchronized (LOCK) {
            List<JSONObject> kept = list();
            int highest = 0;
            for (JSONObject memory : kept) {
                if (memory.optString("text").equalsIgnoreCase(line)) return;
                highest = Math.max(highest, memory.optInt("id"));
            }
            while (kept.size() >= MOST_MEMORIES) kept.remove(0);
            try {
                kept.add(new JSONObject().put("id", highest + 1).put("date", LocalDate.now().toString()).put("text", line));
            } catch (JSONException impossible) {
                throw new IllegalStateException(impossible);
            }
            save(kept);
        }
    }

    boolean forget(String id) {
        synchronized (LOCK) {
            List<JSONObject> kept = list();
            for (int i = 0; i < kept.size(); i++) {
                if (!String.valueOf(kept.get(i).optInt("id")).equals(id.trim())) continue;
                kept.remove(i);
                save(kept);
                return true;
            }
            return false;
        }
    }

    /** What Claude is told. */
    String forClaude() {
        StringBuilder text = new StringBuilder();
        String own = notes();
        if (!own.isEmpty()) {
            text.append("\n\nNotes about the person, which they put into this app themselves. Use them as background when they "
                    + "help, and do not recite them. They are a copy and may be out of date, so go by what the person says now.\n")
                    .append(own);
        } else {
            text.append("\n\nThere are no notes about the person. When they expect you to know something about them, tell them that "
                    + "they can write or open notes in this app, under Settings, What Claude knows.");
        }
        List<JSONObject> kept = list();
        if (!kept.isEmpty()) {
            text.append("\n\nWhat you remembered from earlier talks, each with its id and date:");
            for (JSONObject memory : kept) {
                text.append("\n[").append(memory.optInt("id")).append("] ").append(memory.optString("date")).append(": ")
                        .append(memory.optString("text"));
            }
        }
        return text.toString();
    }

    private List<JSONObject> list() {
        JSONArray all = memories();
        List<JSONObject> list = new ArrayList<JSONObject>();
        for (int i = 0; i < all.length(); i++) if (all.optJSONObject(i) != null) list.add(all.optJSONObject(i));
        return list;
    }

    private void save(List<JSONObject> list) {
        try {
            Files2.write(memories, new JSONArray(list).toString());
        } catch (IOException full) {
            throw new IllegalArgumentException("The phone could not save it");
        }
    }
}
