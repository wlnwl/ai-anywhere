package local.ai.anywhere;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/** Serves only private update APKs to the system installer via a one-time URI grant. */
public final class UpdateApkProvider extends ContentProvider {
    static final String TYPE = "application/vnd.android.package-archive";

    static File file(Context context, String version) {
        if (!UpdateRelease.VERSION.matcher(version).matches()) throw new IllegalArgumentException("Invalid version");
        return new File(context.getCacheDir(), "ai-anywhere-update-" + version + ".apk");
    }

    private File file(Uri uri) {
        List<String> parts = uri.getPathSegments();
        if (parts.size() != 2 || !"apk".equals(parts.get(0))) throw new IllegalArgumentException("Unknown APK");
        return file(getContext(), parts.get(1));
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { file(uri); return TYPE; }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Read only");
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri, String[] projection, String where, String[] args, String sort) {
        File apk = file(uri);
        if (projection == null) projection = new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor result = new MatrixCursor(projection);
        MatrixCursor.RowBuilder row = result.newRow();
        for (String column : projection) {
            if (OpenableColumns.SIZE.equals(column)) row.add(apk.length());
            else if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(apk.getName());
            else row.add(null);
        }
        return result;
    }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String w, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String w, String[] a) { throw new UnsupportedOperationException(); }
}
