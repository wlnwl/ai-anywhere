package local.ai.anywhere;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** A real, macro-free OOXML workbook. Cells are literal strings, never formulas. */
final class NativeSpreadsheet {
    static final String MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    static final int MAX_ROWS = 1000, MAX_COLUMNS = 50, MAX_CELL = 8192;
    static final class Table {
        final String[][] rows;
        final String note;
        Table(String[][] rows, String note) { this.rows = rows; this.note = note; }
        String preview() {
            StringBuilder out = new StringBuilder("识别到 " + rows.length + " 行、" + rows[0].length + " 列。请核对原图，模糊处不补猜。\n");
            for (int r=0; r<Math.min(rows.length,8); r++) out.append(String.join(" | ", rows[r])).append('\n');
            if (rows.length>8) out.append("…其余行保存在表格中\n");
            return out.append(note).toString();
        }
    }
    static Table parse(String raw) throws IOException {
        if (raw == null || raw.length()>1024*1024) throw new IOException("表格结果为空或超过 1 MiB。");
        String value=raw.trim();
        if(value.startsWith("```json\n") && value.endsWith("```")) value=value.substring(8,value.length()-3).trim();
        else if(value.startsWith("```\n") && value.endsWith("```")) value=value.substring(4,value.length()-3).trim();
        try {
            JSONObject object=new JSONObject(value); JSONArray data=object.getJSONArray("rows");
            if(data.length()<1||data.length()>MAX_ROWS) throw new IOException("表格需有 1 至 1000 行。");
            int width=data.getJSONArray(0).length(); if(width<1||width>MAX_COLUMNS) throw new IOException("表格最多 50 列。");
            String[][] rows=new String[data.length()][width]; long total=0;
            for(int r=0;r<data.length();r++) {
                JSONArray row=data.getJSONArray(r); if(row.length()!=width) throw new IOException("识别的行列不齐，请重新核对，未生成误对齐文件。");
                for(int c=0;c<width;c++) {
                    Object cell=row.get(c); if(!(cell instanceof String)) throw new IOException("表格单元格必须是原文字符串。");
                    rows[r][c]=(String)cell; if(rows[r][c].length()>MAX_CELL) throw new IOException("单元格过长。");
                    total+=rows[r][c].length(); if(total>500000) throw new IOException("表格正文超过本机导出范围。");
                    xml(rows[r][c]);
                }
            }
            String note=object.optString("note", ""); if(note.length()>4000) throw new IOException("表格说明过长。");
            return new Table(rows,note);
        } catch(JSONException invalid) { throw new IOException("模型没有返回可核对的表格 JSON；未生成文件。"); }
    }
    static byte[] create(Table table) throws IOException {
        return workbook(java.util.Collections.singletonList(table), java.util.Collections.singletonList("识别表格"));
    }
    static byte[] create(java.util.List<Table> tables, java.util.List<String> sources) throws IOException {
        if (tables == null || sources == null || tables.isEmpty() || tables.size() > 6 || tables.size() != sources.size())
            throw new IOException("工作簿需要 1 至 6 张截图，每张都须有对应来源。");
        java.util.List<Table> all = new java.util.ArrayList<>(); java.util.List<String> names = new java.util.ArrayList<>();
        String[][] index = new String[tables.size()+1][4]; index[0] = new String[]{"截图顺序", "原文件名", "工作表", "识别说明（需核对）"};
        long total=0;
        for(int i=0;i<tables.size();i++) {
            String source=sources.get(i);
            if(source==null||source.isEmpty()||source.length()>200)throw new IOException("截图来源名称无效。");
            xml(source); Table table=tables.get(i); xml(table.note);
            for(String[] row:table.rows)for(String cell:row){total+=cell.length();if(total>1500000)throw new IOException("多图工作簿正文超过 150 万字符，请分批处理。");}
            index[i+1]=new String[]{Integer.toString(i+1),source,"截图 "+(i+1),table.note};
        }
        all.add(new Table(index,""));names.add("来源与说明");
        for(int i=0;i<tables.size();i++){all.add(tables.get(i));names.add("截图 "+(i+1));}
        return workbook(all,names);
    }
    private static byte[] workbook(java.util.List<Table> tables, java.util.List<String> names) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(bytes)) {
            StringBuilder types=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>");
            StringBuilder book=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>");
            StringBuilder rels=new StringBuilder("<?xml version=\"1.0\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
            for(int i=0;i<tables.size();i++) {
                int id=i+1;
                types.append("<Override PartName=\"/xl/worksheets/sheet").append(id).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
                book.append("<sheet name=\"").append(xml(names.get(i))).append("\" sheetId=\"").append(id).append("\" r:id=\"rId").append(id).append("\"/>");
                rels.append("<Relationship Id=\"rId").append(id).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet").append(id).append(".xml\"/>");
                StringBuilder sheet=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
                Table table=tables.get(i);
                for(int r=0;r<table.rows.length;r++) {
                    sheet.append("<row r=\"").append(r+1).append("\">");
                    for(int c=0;c<table.rows[r].length;c++)sheet.append("<c r=\"").append(column(c)).append(r+1).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(xml(table.rows[r][c])).append("</t></is></c>");
                    sheet.append("</row>");
                }
                entry(zip,"xl/worksheets/sheet"+id+".xml",sheet.append("</sheetData></worksheet>").toString());
            }
            entry(zip,"[Content_Types].xml",types.append("</Types>").toString());
            entry(zip,"_rels/.rels","<?xml version=\"1.0\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
            entry(zip,"xl/workbook.xml",book.append("</sheets></workbook>").toString());
            entry(zip,"xl/_rels/workbook.xml.rels",rels.append("</Relationships>").toString());
        }
        return bytes.toByteArray();
    }
    private static void entry(ZipOutputStream zip,String name,String text)throws IOException { zip.putNextEntry(new ZipEntry(name));zip.write(text.getBytes(StandardCharsets.UTF_8));zip.closeEntry(); }
    static String column(int index) { StringBuilder s=new StringBuilder(); for(int n=index+1;n>0;n=(n-1)/26)s.insert(0,(char)('A'+(n-1)%26));return s.toString(); }
    private static String xml(String value)throws IOException {
        for(int i=0;i<value.length();) { int c=value.codePointAt(i); if(!(c==9||c==10||c==13||c>=32&&c<=0xD7FF||c>=0xE000&&c<=0xFFFD||c>=0x10000&&c<=0x10FFFF))throw new IOException("表格含不可保存的控制字符。");i+=Character.charCount(c); }
        return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");
    }
}
