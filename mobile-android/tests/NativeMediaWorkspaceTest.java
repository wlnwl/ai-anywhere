package local.ai.anywhere;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.zip.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.json.*;

/** Actual localhost HTTP + real OOXML bytes; no provider keys, phone or paid jobs. */
public final class NativeMediaWorkspaceTest {
    private static int checks;
    private static final String KEY="fixture-only-key",MODEL="media-model";
    public static void main(String[] args)throws Exception{
        routes();spreadsheet(args.length==0?null:new File(args[0]));protocol();
        System.out.println("NativeMediaWorkspaceTest: "+checks+" checks passed (loopback contracts and actual xlsx; no live paid provider)");
    }
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private interface Throwing{void run()throws Exception;}
    private static void reject(Throwing action,String why)throws Exception{boolean bad=false;try{action.run();}catch(IOException|IllegalArgumentException expected){bad=true;}check(bad,why);}
    private static void routes(){
        for(String phrase:new String[]{"录音转写","/文件 转写","/手机文件 录音纪要","截图转表格","多张截图汇总成Excel","多张截图汇总成 Excel","改图：移除照片里的电线","生成视频：海浪轻轻拍岸","用Seedance生成视频：一只小猫"})check(NativeMediaWorkspace.matches(phrase),"explicit media request opens workspace");
        for(String phrase:new String[]{"介绍一下视频生成","不要改图：测试","帮我分析录音转写原理","搜索生成视频工具","改图：","生成视频：",null})check(!NativeMediaWorkspace.matches(phrase),"discussion and incomplete requests are not executed");
        check(NativeMediaWorkspace.parse("改图：  保留这段提示  ").instruction.equals("  保留这段提示"),"prompt is only a draft at routing time");
        check(!NativeMediaModel.minutesPrompt("fixture speech").contains(KEY),"summary prompt contains only current transcript");
    }
    private static void spreadsheet(File sample)throws Exception{
        NativeSpreadsheet.Table table=NativeSpreadsheet.parse("{\"rows\":[[\"编号\",\"说明\"],[\"0012\",\"<中文&🙂>\"],[\"=HYPERLINK(\\\"bad\\\")\",\"原文\"]],\"note\":\"第3行需核对\"}");
        byte[] bytes=NativeSpreadsheet.create(table);Map<String,byte[]> entries=new HashMap<>();
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(bytes))){for(ZipEntry e;(e=zip.getNextEntry())!=null;){ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] chunk=new byte[512];for(int n;(n=zip.read(chunk))>=0;)out.write(chunk,0,n);entries.put(e.getName(),out.toByteArray());}}
        check(entries.size()==5,"real workbook contains package relationships and worksheet");
        DocumentBuilderFactory factory=DocumentBuilderFactory.newInstance();factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        for(byte[] xml:entries.values()){factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));check(true,"all OOXML parts are well formed");}
        String sheet=new String(entries.get("xl/worksheets/sheet1.xml"),StandardCharsets.UTF_8);
        check(sheet.contains("0012")&&sheet.contains("&lt;中文&amp;🙂&gt;"),"preserves zeros, Unicode and escapes literal XML");
        check(sheet.contains("=HYPERLINK")&&!sheet.contains("<f>"),"formula-shaped source remains a string, not executable formula");
        check(NativeSpreadsheet.column(25).equals("Z")&&NativeSpreadsheet.column(26).equals("AA")&&NativeSpreadsheet.column(49).equals("AX"),"correct Excel column addressing");
        check(table.preview().contains("3 行、2 列")&&table.preview().contains("需核对"),"preview includes actual shape and uncertainty note");
        reject(()->NativeSpreadsheet.parse("{\"rows\":[[\"x\"],[\"x\",\"y\"]]}"),"ragged table rejected");
        reject(()->NativeSpreadsheet.parse("{\"rows\":[[12]]}"),"number coercion cannot destroy source text");
        reject(()->NativeSpreadsheet.parse("{\"rows\":[[\"\\u0000\"]]}"),"XML controls rejected");
        reject(()->NativeSpreadsheet.parse("{\"rows\":[]}"),"empty table rejected");
        reject(()->NativeSpreadsheet.parse("not json"),"unstructured model output is not saved as fake xlsx");
        if(sample!=null){Files.write(sample.toPath(),bytes);check(sample.length()>0,"sample XLSX artifact written");}
        NativeSpreadsheet.Table other=NativeSpreadsheet.parse("{\"rows\":[[\"日期\",\"金额\"],[\"2026-12-09\",\"0008.00\"]],\"note\":\"第二张来源说明\"}");
        byte[] multi=NativeSpreadsheet.create(java.util.Arrays.asList(table,other),java.util.Arrays.asList("截图 B & 先选.png","截图 A 后选.png"));
        Map<String,String> parts=new HashMap<>();
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(multi))){for(ZipEntry entry;(entry=zip.getNextEntry())!=null;){ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] chunk=new byte[1024];for(int n;(n=zip.read(chunk))>=0;)out.write(chunk,0,n);byte[] xml=out.toByteArray();factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));parts.put(entry.getName(),new String(xml,StandardCharsets.UTF_8));check(true,"multi-workbook XML part is well formed");}}
        check(parts.size()==7,"one actual workbook contains source index and two worksheets");
        String book=parts.get("xl/workbook.xml"),index=parts.get("xl/worksheets/sheet1.xml"),first=parts.get("xl/worksheets/sheet2.xml"),second=parts.get("xl/worksheets/sheet3.xml");
        check(book.contains("来源与说明")&&book.contains("截图 1")&&book.contains("截图 2"),"source worksheet and stable distinct table names");
        check(index.indexOf("截图 B &amp; 先选.png")<index.indexOf("截图 A 后选.png"),"picker order preserved without alphabetic resort");
        check(index.contains("第3行需核对")&&index.contains("第二张来源说明"),"per-screenshot uncertainty notes survive export");
        check(first.contains("编号")&&!first.contains("金额")&&second.contains("金额")&&!second.contains("编号"),"different headers retained per screenshot, never merged by position");
        check(first.contains("=HYPERLINK")&&!first.contains("<f>")&&second.contains("0008.00"),"multi-sheet cells retain literals and leading zeros");
        reject(()->NativeSpreadsheet.create(java.util.Arrays.asList(table,other),java.util.Collections.singletonList("缺少来源")),"every source must align with its actual table");
        reject(()->NativeSpreadsheet.create(java.util.Collections.emptyList(),java.util.Collections.emptyList()),"no empty fake workbook");
        reject(()->NativeSpreadsheet.create(java.util.Collections.nCopies(7,table),java.util.Collections.nCopies(7,"source")),"workbook screenshot cap enforced");
        NativeMediaWorkspace.tableLimits(6,10*1024*1024);check(true,"six images and exact byte limit accepted");
        reject(()->NativeMediaWorkspace.tableLimits(7,1),"too many screenshots rejected before upload");
        reject(()->NativeMediaWorkspace.tableLimits(1,10*1024*1024+1),"total JPEG cap enforced");
        reject(()->NativeMediaWorkspace.tableLimits(0,0),"empty selection not a table run");
        if(sample!=null){File combined=new File(sample.getParentFile(),"screenshots-combined-sample.xlsx");Files.write(combined.toPath(),multi);check(combined.length()>0,"real combined XLSX artifact written");}
    }
    private static LocalAgentRunner.Config config(){return new LocalAgentRunner.Config("https://api.fixture.invalid/custom/v1","text-model",KEY);}
    private static void protocol()throws Exception{
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);ExecutorService pool=Executors.newCachedThreadPool();server.setExecutor(pool);
        List<Request> captured=Collections.synchronizedList(new ArrayList<>());AtomicReference<Responder> responder=new AtomicReference<>();
        server.createContext("/",exchange->{
            ByteArrayOutputStream request=new ByteArrayOutputStream();byte[] buf=new byte[4096];for(int n;(n=exchange.getRequestBody().read(buf))>=0;)request.write(buf,0,n);
            captured.add(new Request(exchange.getRequestURI().toString(),exchange.getRequestMethod(),exchange.getRequestHeaders().getFirst("Authorization"),exchange.getRequestHeaders().getFirst("x-goog-api-key"),request.toByteArray()));
            try{responder.get().respond(exchange);}catch(Exception failed){exchange.close();}
        });server.start();File dir=Files.createTempDirectory("native-media-host-").toFile();File input=new File(dir,"private-human-filename.wav");Files.write(input.toPath(),"RIFFfixture-WAVE-body".getBytes(StandardCharsets.US_ASCII));
        NativeMediaHttp.Connections connections=url->{check("https".equals(url.getProtocol()),"production endpoint is HTTPS before test mapping");return(HttpURLConnection)new URL("http://127.0.0.1:"+server.getAddress().getPort()+url.getFile()).openConnection(Proxy.NO_PROXY);};
        NativeMediaHttp http=new NativeMediaHttp(connections,4000,1,5000);
        try{
            check(NativeMediaHttp.base(config()).equals("https://api.fixture.invalid/custom/v1"),"custom base prefix preserved");
            LocalAgentRunner.Config single=new LocalAgentRunner.Config(LocalAgentRunner.Provider.OPENAI_RESPONSES,"https://responses","m",KEY);
            check(NativeMediaHttp.endpoint(single,"/images/edits").equals("https://responses/v1/images/edits"),"host named responses is not treated as a path suffix");
            reject(()->NativeMediaHttp.https("http://example.com/file"),"no TLS downgrade");
            reject(()->NativeMediaHttp.https("https://secret@example.com/file"),"no URL credentials");
            reject(()->NativeMediaHttp.openAi(new LocalAgentRunner.Config(LocalAgentRunner.Provider.ANTHROPIC,"https://anthropic.fixture.invalid","m",KEY)),"no implicit cross-provider credential routing");
            responder.set(e->send(e,200,"{\"text\":\"实际录音转写样本\"}"));
            String text=http.transcribe(config(),MODEL,input,"audio/wav",new NativeMediaHttp.Token());check(text.equals("实际录音转写样本"),"real multipart response parsed");
            Request first=captured.get(captured.size()-1);String multipart=new String(first.body,StandardCharsets.UTF_8);
            check(first.path.equals("/custom/v1/audio/transcriptions")&&first.auth.equals("Bearer "+KEY),"exact transcription path and auth");
            check(multipart.contains("name=\"model\"")&&multipart.contains(MODEL)&&multipart.contains("name=\"file\"")&&multipart.contains("RIFFfixture-WAVE-body"),"multipart includes actual selected bytes and model");
            check(!multipart.contains(input.getName())&&!first.path.contains(KEY),"private filename and key not put in URL");
            int before=captured.size();NativeMediaHttp.Token cancelled=new NativeMediaHttp.Token();cancelled.cancel();reject(()->http.transcribe(config(),MODEL,input,"audio/wav",cancelled),"pre-cancel prevents upload");check(captured.size()==before,"cancelled request made zero HTTP");
            responder.set(e->{e.getResponseHeaders().add("Location","https://evil.fixture.invalid/steal");send(e,307,"{}");});
            before=captured.size();reject(()->http.transcribe(config(),MODEL,input,"audio/wav",new NativeMediaHttp.Token()),"auth redirects rejected");check(captured.size()==before+1,"redirect did not receive key or second request");
            byte[] png=Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Wl6m4QAAAAASUVORK5CYII=");String encoded=Base64.getEncoder().encodeToString(png);
            responder.set(e->send(e,200,"{\"data\":[{\"b64_json\":\""+encoded+"\"}]}"));
            NativeMediaHttp.Binary image=http.editImage(config(),"gpt-image-test",input,"保留主体，调整背景",new NativeMediaHttp.Token());
            check(Arrays.equals(png,image.bytes)&&image.mime.equals("image/png"),"OpenAI image yields actual decoded PNG bytes");
            Request edited=captured.get(captured.size()-1);check(edited.path.equals("/custom/v1/images/edits")&&new String(edited.body,StandardCharsets.UTF_8).contains("name=\"image\""),"image edit uses selected multipart protocol");
            LocalAgentRunner.Config gemini=new LocalAgentRunner.Config(LocalAgentRunner.Provider.GEMINI,"https://gemini.fixture.invalid/prefix","text-model",KEY);
            responder.set(e->send(e,200,"{\"candidates\":[{\"content\":{\"parts\":[{\"inlineData\":{\"mimeType\":\"image/png\",\"data\":\""+encoded+"\"}}]}}]}"));
            image=http.editImage(gemini,"image-model",input,"改背景",new NativeMediaHttp.Token());Request gi=captured.get(captured.size()-1);
            check(image.bytes.length==png.length&&gi.path.equals("/prefix/v1beta/models/image-model:generateContent"),"Gemini native image protocol and custom prefix");
            check(gi.auth==null&&KEY.equals(gi.google),"Gemini key isolated to its own header");JSONObject gb=new JSONObject(new String(gi.body,StandardCharsets.UTF_8));check(gb.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(1).equals("IMAGE"),"native image output explicitly requested");
            reject(()->http.editImage(gemini,"../other",input,"prompt",new NativeMediaHttp.Token()),"model cannot inject path components");
            AtomicInteger polls=new AtomicInteger();byte[] mp4={0,0,0,24,'f','t','y','p','i','s','o','m',0,0,0,0,'m','p','4','2'};
            responder.set(e->{String path=e.getRequestURI().getPath();if(path.endsWith("/contents/generations/tasks"))send(e,200,"{\"id\":\"job_123\"}");else if(path.endsWith("/job_123"))send(e,200,polls.getAndIncrement()==0?"{\"status\":\"running\"}":"{\"status\":\"succeeded\",\"content\":{\"video_url\":\"https://cdn.fixture.invalid/generated.mp4?signature=sample\"}}");else{e.sendResponseHeaders(200,mp4.length);e.getResponseBody().write(mp4);e.close();}});
            NativeMediaHttp.VideoJob job=http.submitSeedance(config(),"doubao-seedance-test",null,"海浪",new NativeMediaHttp.Token());check(job.id.equals("job_123"),"one submitted job identity retained");
            Request submit=captured.get(captured.size()-1);JSONObject body=new JSONObject(new String(submit.body,StandardCharsets.UTF_8));check(body.getInt("execution_expires_after")==3600&&body.getInt("duration")==5&&body.getString("ratio").equals("16:9"),"bounded seedance request mirrors Mika protocol");
            File video=new File(dir,"result.mp4");http.awaitSeedance(job,video,new NativeMediaHttp.Token(),ignored->{});
            check(Arrays.equals(Files.readAllBytes(video.toPath()),mp4)&&polls.get()==2,"poll same job and stream artifact bytes");Request download=captured.get(captured.size()-1);check(download.auth==null&&download.google==null,"artifact CDN never receives model credentials");
            long creates=captured.stream().filter(r->r.path.endsWith("/contents/generations/tasks")&&r.method.equals("POST")).count();check(creates==1,"polling never resubmits paid generation");
            responder.set(e->{Thread.sleep(1500);send(e,200,"{\"text\":\"late\"}");});NativeMediaHttp.Token stopping=new NativeMediaHttp.Token();CountDownLatch finished=new CountDownLatch(1);AtomicReference<Throwable> result=new AtomicReference<>();
            Thread worker=new Thread(()->{try{http.transcribe(config(),MODEL,input,"audio/wav",stopping);}catch(Throwable stopped){result.set(stopped);}finally{finished.countDown();}});stopping.worker=worker;worker.start();Thread.sleep(100);stopping.cancel();check(finished.await(2,TimeUnit.SECONDS)&&result.get() instanceof InterruptedIOException,"cancel disconnects blocked upload/response and never returns late result");
            reject(()->NativeMediaHttp.imageBytes("not base64"),"invalid image rejected");reject(()->NativeMediaHttp.imageBytes(Base64.getEncoder().encodeToString("<html>".getBytes(StandardCharsets.UTF_8))),"HTML cannot become image artifact");
        }finally{server.stop(0);pool.shutdownNow();for(File file:Objects.requireNonNull(dir.listFiles()))file.delete();dir.delete();}
    }
    private interface Responder{void respond(com.sun.net.httpserver.HttpExchange e)throws Exception;}
    private static void send(com.sun.net.httpserver.HttpExchange e,int code,String text)throws IOException{byte[] bytes=text.getBytes(StandardCharsets.UTF_8);e.sendResponseHeaders(code,bytes.length);e.getResponseBody().write(bytes);e.close();}
    private static final class Request{final String path,method,auth,google;final byte[] body;Request(String path,String method,String auth,String google,byte[] body){this.path=path;this.method=method;this.auth=auth;this.google=google;this.body=body;}}
}
