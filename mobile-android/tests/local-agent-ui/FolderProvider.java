package local.ai.anywhere.qa;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Read-only fixture in the QA package, exposed through the normal Android folder picker. */
public final class FolderProvider extends DocumentsProvider {
    static final String TITLE = "AI Anywhere folder QA";
    static final String BODY = payload();
    private static String payload() {
        StringBuilder text = new StringBuilder("begin ");
        while (text.length() < 2047) text.append('a');
        return text.append("中文🦊 END\r\nINFO settled\r\nERROR_LITERAL [a+b] at step 2\n正常结束\n").toString();
    }
    @Override public boolean onCreate() { return true; }
    @Override public Cursor queryRoots(String[] columns) {
        MatrixCursor c = new MatrixCursor(columns != null ? columns : new String[]{Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_FLAGS, Root.COLUMN_TITLE, Root.COLUMN_MIME_TYPES, Root.COLUMN_ICON});
        MatrixCursor.RowBuilder row = c.newRow();
        row.add(Root.COLUMN_ROOT_ID,"qa").add(Root.COLUMN_DOCUMENT_ID,"root").add(Root.COLUMN_TITLE,TITLE)
                .add(Root.COLUMN_FLAGS,Root.FLAG_SUPPORTS_IS_CHILD | Root.FLAG_LOCAL_ONLY)
                .add(Root.COLUMN_ICON,android.R.drawable.ic_menu_agenda).add(Root.COLUMN_MIME_TYPES,"*/*");
        return c;
    }
    @Override public Cursor queryDocument(String id,String[] columns) throws FileNotFoundException {
        MatrixCursor c = cursor(columns); add(c,id); return c;
    }
    @Override public Cursor queryChildDocuments(String id,String[] columns,String sort) throws FileNotFoundException {
        MatrixCursor c = cursor(columns);
        if ("root".equals(id)) add(c,"logs");
        else if ("logs".equals(id)) {
            add(c,"nested"); add(c,"data"); for (int i=0;i<18;i++) add(c,"info"+i);
        } else if ("nested".equals(id)) add(c,"text");
        else throw new FileNotFoundException();
        return c;
    }
    @Override public boolean isChildDocument(String parent,String child) {
        if (parent.equals(child)) return false;
        if ("root".equals(parent)) return child.matches("logs|nested|text|data|info[0-9]+");
        if ("logs".equals(parent)) return child.matches("nested|text|data|info[0-9]+");
        return "nested".equals(parent) && "text".equals(child);
    }
    private static MatrixCursor cursor(String[] columns) {
        return new MatrixCursor(columns!=null?columns:new String[]{Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_FLAGS,Document.COLUMN_SIZE});
    }
    private static void add(MatrixCursor c,String id) throws FileNotFoundException {
        String name, mime;
        if (id.equals("root") || id.equals("logs") || id.equals("nested")) {
            name=id.equals("root")?TITLE:id; mime=Document.MIME_TYPE_DIR;
        } else if (id.equals("text")) {name="example.log";mime="text/plain";}
        else if (id.equals("data")) {name="binary.bin";mime="application/octet-stream";}
        else if(id.matches("info[0-9]+")) {name=id+".txt";mime="text/plain";}
        else throw new FileNotFoundException(id);
        c.newRow().add(Document.COLUMN_DOCUMENT_ID,id).add(Document.COLUMN_DISPLAY_NAME,name)
                .add(Document.COLUMN_MIME_TYPE,mime).add(Document.COLUMN_FLAGS,0).add(Document.COLUMN_SIZE,0);
    }
    @Override public ParcelFileDescriptor openDocument(String id,String mode,CancellationSignal signal) throws FileNotFoundException {
        if (!"r".equals(mode) || !("text".equals(id) || id.matches("info[0-9]+")) || "info5".equals(id)) throw new FileNotFoundException();
        byte[] body;
        if ("text".equals(id)) body=BODY.getBytes(StandardCharsets.UTF_8);
        else if ("info0".equals(id)) {
            StringBuilder many=new StringBuilder();for(int i=0;i<35;i++)many.append("LIMIT_MARK line ").append(i).append('\n');
            body=many.toString().getBytes(StandardCharsets.UTF_8);
        } else if ("info1".equals(id)) {
            char[] prefix=new char[65535];java.util.Arrays.fill(prefix,'x');body=(new String(prefix)+"中TAIL_SENTINEL").getBytes(StandardCharsets.UTF_8);
        } else if ("info2".equals(id)) body=new byte[]{(byte)0xff};
        else if ("info4".equals(id)) body=new byte[]{0,1,2};
        else body=(id+" boot ok\nfinished\n").getBytes(StandardCharsets.UTF_8);
        File file = new File(getContext().getCacheDir(),"folder-test-"+id+".txt");
        try (FileOutputStream output=new FileOutputStream(file)) {output.write(body);}
        catch(IOException error) {throw new FileNotFoundException();}
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }
}
