package app.redgrab;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;

import java.io.InputStream;
import java.util.ArrayList;

/**
 * Stands in for Subtrackt in the device tests: it is in the tests' own package, takes what the app sends the way
 * Subtrackt is asked to (see SubtracktShare), and writes on its screen what arrived, as shapes and counts only.
 * It runs in the tests' own process, apart from the app, so the files it reads are read with the permission
 * the send gave it and nothing else. Written in Java: that process has no Kotlin library.
 */
public class StandInReceiver extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        show(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        show(intent);
    }

    @SuppressWarnings("deprecation")
    private void show(Intent in) {
        String text = in.getStringExtra(Intent.EXTRA_TEXT);
        int lines = 0, links = 0;
        if (text != null) for (String l : text.split("\n")) {
            lines++;
            if (l.matches("https://www\\.redgifs\\.com/watch/[a-z0-9]+")) links++;
        }
        ArrayList<Uri> streams = new ArrayList<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(in.getAction())) {
            ArrayList<Uri> all = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (all != null) streams.addAll(all);
        } else {
            Uri one = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (one != null) streams.add(one);
        }
        int readable = 0;
        for (Uri u : streams) {
            try (InputStream s = getContentResolver().openInputStream(u)) {
                byte[] b = new byte[65536];
                long n = 0;
                int r;
                while ((r = s.read(b)) > 0) n += r;
                if (n > 1000) readable++;
            } catch (Exception e) {
                // Not readable: counted as such.
            }
        }
        String action = in.getAction() == null ? "?" : in.getAction().substring(in.getAction().lastIndexOf('.') + 1);
        TextView v = new TextView(this);
        v.setText("stand-in: " + action + " | " + in.getType() + " | links " + links + " of " + lines
            + " | files " + streams.size() + " readable " + readable);
        setContentView(v);
    }
}
