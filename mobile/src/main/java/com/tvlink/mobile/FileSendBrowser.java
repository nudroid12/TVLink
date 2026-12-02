package com.tvlink.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

final class FileSendBrowser {
    static void show(Activity activity, File root, Consumer<File> selected) {
        open(activity, root, root, selected);
    }

    private static void open(Activity activity, File root, File folder, Consumer<File> selected) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        File[] entries = folder.listFiles(file -> !file.getName().startsWith(".")
                && file.canRead() && inside(root, file));
        if (entries == null) {
            Toast.makeText(activity, "Cannot read this folder.", Toast.LENGTH_LONG).show();
            return;
        }
        Arrays.sort(entries, Comparator.comparing((File file) -> !file.isDirectory())
                .thenComparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        List<File> choices = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        if (!folder.equals(root)) {
            choices.add(folder.getParentFile());
            labels.add("↑ Parent folder");
        }
        for (File entry : entries) {
            choices.add(entry);
            labels.add(entry.isDirectory() ? "▸ " + entry.getName() : entry.getName());
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle("Send file · " + folder.getAbsolutePath())
                .setNegativeButton("Cancel", null);
        if (choices.isEmpty()) {
            builder.setMessage("This folder is empty.");
        } else {
            builder.setItems(labels.toArray(new String[0]), (dialog, index) -> {
                File file = choices.get(index);
                if (file.isDirectory()) open(activity, root, file, selected);
                else selected.accept(file);
            });
        }
        if (!folder.equals(root)) {
            builder.setNeutralButton("Up", (dialog, which) ->
                    open(activity, root, folder.getParentFile(), selected));
        }
        builder.show();
    }

    private static boolean inside(File root, File file) {
        try {
            return file.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator);
        } catch (IOException error) {
            return false;
        }
    }

    private FileSendBrowser() {}
}
