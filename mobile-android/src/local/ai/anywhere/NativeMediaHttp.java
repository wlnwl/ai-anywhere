package local.ai.anywhere;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.json.*;

/** Explicit media protocols. No tools, redirects, retrying POSTs, URL keys, history, or hidden uploads. */
final class NativeMediaHttp {
    static final int MAX_AUDIO=20*1024*1024, MAX_IMAGE=16*1024*1024, MAX_VIDEO=100*1024*1024;
    interface Connections { HttpURLConnection open(URL url) throws IOException; }
    static final class Token implements LocalAgentRunner.Cancellation {
        private volatile boolean cancelled;
        volatile Thread worker;
        private Runnable hook;
        public boolean isCancelled(){return cancelled;}
        public void throwIfCancelled()throws InterruptedIOException{if(cancelled||Thread.currentThread().isInterrupted())throw new InterruptedIOException("本次处理已停止。");}
        public void onCancel(Runnable action){ boolean now; synchronized(this){hook=action;now=cancelled;}if(now&&action!=null)closeAsync(action); }
        void cancel(){Runnable action;synchronized(this){cancelled=true;action=hook;hook=null;}if(worker!=null)worker.interrupt();if(action!=null)closeAsync(action);}
        private static void closeAsync(Runnable action){Thread thread=new Thread(action,"native-media-cancel");thread.setDaemon(true);thread.start();}
    }
    static final class Binary {
        final byte[] bytes; final String mime, extension;
        Binary(byte[] bytes,String mime,String extension){this.bytes=bytes;this.mime=mime;this.extension=extension;}
    }
    static final class VideoJob {
        final String id;
        final LocalAgentRunner.Config config;
        VideoJob(String id,LocalAgentRunner.Config config){this.id=id;this.config=config;}
    }
    private final Connections connections;
    private final int timeoutMs,pollMs,totalVideoMs;
    NativeMediaHttp(){this(url->(HttpURLConnection)url.openConnection(),180000,5000,20*60*1000);}
    NativeMediaHttp(Connections connections,int timeoutMs,int pollMs,int totalVideoMs){this.connections=connections;this.timeoutMs=timeoutMs;this.pollMs=pollMs;this.totalVideoMs=totalVideoMs;}

    static String base(LocalAgentRunner.Config config)throws IOException {
        try {
            URI uri=new URI(config.endpoint); String path=uri.getRawPath();
            if(config.provider==LocalAgentRunner.Provider.GEMINI){int at=path.lastIndexOf("/models/");if(at<0)throw new IOException("Gemini 配置地址无效。");path=path.substring(0,at);}
            else {String suffix=config.provider==LocalAgentRunner.Provider.ANTHROPIC?"/messages":config.provider==LocalAgentRunner.Provider.OPENAI_RESPONSES?"/responses":"/chat/completions";
                if(!path.endsWith(suffix))throw new IOException("模型配置缺少已知接口路径。");path=path.substring(0,path.length()-suffix.length());}
            return uri.getScheme()+"://"+uri.getRawAuthority()+path;
        }catch(URISyntaxException invalid){throw new IOException("模型地址无效。");}
    }
    static String endpoint(LocalAgentRunner.Config config,String path)throws IOException{return base(config)+path;}
    static void openAi(LocalAgentRunner.Config config)throws IOException{
        if(config==null||config.provider!=LocalAgentRunner.Provider.OPENAI_COMPATIBLE&&config.provider!=LocalAgentRunner.Provider.OPENAI_RESPONSES)
            throw new IOException("此流程需要明确选择 OpenAI 兼容配置；不会将其他协议的凭据转交给它。");
    }
    static String model(String value)throws IOException{if(value==null||!value.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,199}"))throw new IOException("请填写有效的媒体模型 ID。");return value;}
    String transcribe(LocalAgentRunner.Config config,String model,File audio,String mime,Token token)throws IOException{
        openAi(config); model(model);if(audio.length()<1||audio.length()>MAX_AUDIO)throw new IOException("录音需在 20 MiB 以内。");
        Map<String,String> values=new LinkedHashMap<>();values.put("model",model);values.put("response_format","json");
        JSONObject reply=multipart(endpoint(config,"/audio/transcriptions"),config.apiKey,values,"file",audio,audioName(mime),mime,token,2*1024*1024);
        Object text=reply.opt("text");if(!(text instanceof String)||((String)text).trim().isEmpty()||((String)text).length()>180000)throw new IOException("服务没有返回有效转写正文，原录音未被修改。");
        return (String)text;
    }
    Binary editImage(LocalAgentRunner.Config config,String mediaModel,File image,String prompt,Token token)throws IOException{
        model(mediaModel); prompt(prompt);
        JSONObject reply;
        if(config.provider==LocalAgentRunner.Provider.GEMINI){
            if(!mediaModel.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,199}"))throw new IOException("Gemini 图像模型 ID 无效。");
            try{
                JSONObject part=new JSONObject().put("inlineData",new JSONObject().put("mimeType","image/jpeg").put("data",Base64.getEncoder().encodeToString(file(image,3*1024*1024,token))));
                JSONObject body=new JSONObject().put("contents",new JSONArray().put(new JSONObject().put("role","user").put("parts",new JSONArray().put(new JSONObject().put("text",prompt)).put(part))))
                        .put("generationConfig",new JSONObject().put("responseModalities",new JSONArray().put("TEXT").put("IMAGE")));
                reply=json(endpoint(config,"/models/"+mediaModel+":generateContent"),"POST",config.apiKey,true,body,token,24*1024*1024);
                JSONArray candidates=reply.optJSONArray("candidates"); if(candidates==null||candidates.length()!=1)throw new IOException("Gemini 没有返回单张可保存图像。");
                JSONArray parts=candidates.getJSONObject(0).getJSONObject("content").getJSONArray("parts"); Binary found=null;
                for(int i=0;i<parts.length();i++){JSONObject data=parts.getJSONObject(i).optJSONObject("inlineData");if(data==null)data=parts.getJSONObject(i).optJSONObject("inline_data");if(data!=null){if(found!=null)throw new IOException("服务返回多张图像，请使用单张生成配置。");found=imageBytes(data.getString("data"));}}
                if(found==null)throw new IOException("模型未生成图像，可能不支持图片输出或拒绝了请求。请检查所选图像模型。");return found;
            }catch(JSONException invalid){throw new IOException("Gemini 图像回执格式无效。");}
        }
        openAi(config); Map<String,String> values=new LinkedHashMap<>();values.put("model",mediaModel);values.put("prompt",prompt);values.put("n","1");values.put("output_format","png");
        reply=multipart(endpoint(config,"/images/edits"),config.apiKey,values,"image",image,"selected.jpg","image/jpeg",token,24*1024*1024);
        try{JSONArray data=reply.getJSONArray("data");if(data.length()!=1)throw new IOException("服务没有返回单张图像。");return imageBytes(data.getJSONObject(0).getString("b64_json"));}
        catch(JSONException invalid){throw new IOException("图像服务没有返回内嵌成品；本流程不跟随任意图片网址。");}
    }
    VideoJob submitSeedance(LocalAgentRunner.Config config,String mediaModel,File image,String prompt,Token token)throws IOException{
        openAi(config);model(mediaModel);prompt(prompt);
        try{
            JSONArray content=new JSONArray().put(new JSONObject().put("type","text").put("text",prompt));
            if(image!=null)content.put(new JSONObject().put("type","image_url").put("role","first_frame").put("image_url",new JSONObject().put("url","data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(file(image,3*1024*1024,token)))));
            JSONObject body=new JSONObject().put("model",mediaModel).put("content",content).put("duration",5).put("resolution","720p").put("ratio",image==null?"16:9":"adaptive").put("execution_expires_after",3600);
            JSONObject reply=json(endpoint(config,"/contents/generations/tasks"),"POST",config.apiKey,false,body,token,1024*1024);
            String id=reply.optString("id","");if(!id.matches("[A-Za-z0-9_-]{1,160}"))throw new IOException("视频请求已返回，但任务编号无效；请先在服务商核对，勿重复创建。");
            return new VideoJob(id,config);
        }catch(JSONException invalid){throw new IOException("视频请求格式无效。");}
        catch(IOException uncertain){if(token.isCancelled())throw uncertain;throw new IOException("未取得可确认的视频任务回执；请求可能已计费，请先在服务商检查，勿直接重复创建。");}
    }
    void awaitSeedance(VideoJob job,File output,Token token,Consumer<String> progress)throws IOException{
        long began=System.nanoTime();
        while((System.nanoTime()-began)/1000000<totalVideoMs){
            token.throwIfCancelled();JSONObject reply=json(endpoint(job.config,"/contents/generations/tasks/"+job.id),"GET",job.config.apiKey,false,null,token,1024*1024);
            String state=reply.optString("status","");
            if("succeeded".equals(state)){
                JSONObject content=reply.optJSONObject("content");String url=content==null?"":content.optString("video_url","");
                download(url,output,token);return;
            }
            if(Arrays.asList("failed","cancelled","expired").contains(state))throw new IOException("视频任务已结束但未产出："+state+"。未重新提交。");
            if(!"queued".equals(state)&&!"running".equals(state))throw new IOException("视频任务状态无法核对。已保留任务编号，可稍后继续查询。");
            progress.accept("queued".equals(state)?"视频任务已提交，等待服务商处理…":"服务商正在生成视频…");
            try{Thread.sleep(pollMs);}catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new InterruptedIOException("视频查询已停止，服务商任务可能仍在运行。");}
        }
        throw new IOException("本次查询已达时限，视频任务可能仍在运行。可继续查询同一任务，不必重新创建。");
    }
    private JSONObject multipart(String url,String key,Map<String,String> fields,String field,File source,String name,String mime,Token token,int limit)throws IOException{
        String boundary="AIA"+UUID.randomUUID().toString().replace("-","");StringBuilder prefix=new StringBuilder();
        for(Map.Entry<String,String> item:fields.entrySet())prefix.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"").append(item.getKey()).append("\"\r\n\r\n").append(item.getValue()).append("\r\n");
        prefix.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"").append(field).append("\"; filename=\"").append(name).append("\"\r\nContent-Type: ").append(mime).append("\r\n\r\n");
        byte[] first=prefix.toString().getBytes(StandardCharsets.UTF_8),last=("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8);
        return parse(request(url,"POST",key,false,"multipart/form-data; boundary="+boundary,first.length+source.length()+last.length,stream->{stream.write(first);try(InputStream input=new FileInputStream(source)){copy(input,stream,MAX_AUDIO,token);}stream.write(last);},token,limit));
    }
    private JSONObject json(String url,String method,String key,boolean gemini,JSONObject body,Token token,int limit)throws IOException{
        byte[] bytes=body==null?null:body.toString().getBytes(StandardCharsets.UTF_8);
        return parse(request(url,method,key,gemini,"application/json",bytes==null?0:bytes.length,bytes==null?null:out->out.write(bytes),token,limit));
    }
    private interface Writer {void write(OutputStream output)throws IOException;}
    private byte[] request(String url,String method,String key,boolean gemini,String mime,long size,Writer writer,Token token,int limit)throws IOException{
        token.throwIfCancelled();HttpURLConnection connection=connections.open(https(url));AtomicBoolean expired=new AtomicBoolean();Timer timer=new Timer(true);
        token.onCancel(connection::disconnect);timer.schedule(new TimerTask(){public void run(){expired.set(true);connection.disconnect();}},timeoutMs);
        try{
            connection.setInstanceFollowRedirects(false);connection.setUseCaches(false);connection.setConnectTimeout(Math.min(timeoutMs,20000));connection.setReadTimeout(timeoutMs);connection.setRequestMethod(method);
            if(key!=null)connection.setRequestProperty(gemini?"x-goog-api-key":"Authorization",gemini?key:"Bearer "+key);
            if(writer!=null){connection.setDoOutput(true);connection.setRequestProperty("Content-Type",mime);connection.setFixedLengthStreamingMode(size);try(OutputStream output=connection.getOutputStream()){token.throwIfCancelled();writer.write(output);}}
            token.throwIfCancelled();int status=connection.getResponseCode();if(status<200||status>=300)throw new IOException(status>=300&&status<400?"服务返回重定向；已停止，未转交凭据。":"媒体服务返回 HTTP "+status+"；请检查接口、媒体模型与额度。");
            if(connection.getContentLengthLong()>limit)throw new IOException("服务结果超过本机处理上限。");
            try(InputStream input=connection.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){copy(input,out,limit,token);token.throwIfCancelled();return out.toByteArray();}
        }catch(IOException failure){token.throwIfCancelled();if(expired.get()||failure instanceof SocketTimeoutException)throw new IOException("媒体请求超时；不会自动重发。");throw failure;}
        finally{timer.cancel();token.onCancel(null);connection.disconnect();}
    }
    private void download(String url,File output,Token token)throws IOException{
        URL checked=https(url);String host=checked.getHost().toLowerCase(Locale.ROOT);
        if(host.equals("localhost")||host.endsWith(".local")||host.matches("[0-9.]+")||host.contains(":"))throw new IOException("视频服务返回了不支持的下载地址。");
        // The signed artifact link is never given the API key and never followed through redirects.
        HttpURLConnection c=connections.open(checked);Timer timer=new Timer(true);token.onCancel(c::disconnect);timer.schedule(new TimerTask(){public void run(){c.disconnect();}},timeoutMs);
        boolean complete=false;
        try{
            c.setInstanceFollowRedirects(false);c.setUseCaches(false);c.setConnectTimeout(20000);c.setReadTimeout(timeoutMs);
            if(c.getResponseCode()!=200)throw new IOException("视频成品下载失败，已保留原任务，可重新查询。");
            if(c.getContentLengthLong()>MAX_VIDEO)throw new IOException("视频成品超过 100 MiB。");
            try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(output)){copy(in,out,MAX_VIDEO,token);}
            try(InputStream in=new FileInputStream(output)){byte[] head=new byte[12];if(in.read(head)!=12||head[4]!='f'||head[5]!='t'||head[6]!='y'||head[7]!='p')throw new IOException("下载结果不是可识别的 MP4 文件。");}
            token.throwIfCancelled();complete=true;
        }finally{timer.cancel();token.onCancel(null);c.disconnect();if(!complete)output.delete();}
    }
    static void prompt(String prompt)throws IOException{if(prompt==null||prompt.trim().isEmpty()||prompt.length()>4000||prompt.indexOf('\0')>=0)throw new IOException("请填写 1 至 4000 字符的明确要求。");}
    static URL https(String value)throws IOException{try{URI uri=new URI(value);if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getFragment()!=null||uri.getPort()==0||uri.getPort()>65535)throw new IOException("仅支持无账号片段的 HTTPS 地址。");return uri.toURL();}catch(URISyntaxException invalid){throw new IOException("服务地址无效。");}}
    private static JSONObject parse(byte[] bytes)throws IOException{try{return new JSONObject(new String(bytes,StandardCharsets.UTF_8));}catch(JSONException invalid){throw new IOException("媒体服务返回了无效 JSON。");}}
    static Binary imageBytes(String encoded)throws IOException{
        if(encoded==null||encoded.length()>MAX_IMAGE*4/3+8)throw new IOException("生成图像过大。");
        byte[] bytes;try{bytes=Base64.getDecoder().decode(encoded);}catch(IllegalArgumentException invalid){throw new IOException("生成图像编码无效。");}
        if(bytes.length>8&&bytes[0]==(byte)137&&bytes[1]=='P'&&bytes[2]=='N'&&bytes[3]=='G'&&bytes[4]==13&&bytes[5]==10&&bytes[6]==26&&bytes[7]==10)return new Binary(bytes,"image/png","png");
        if(bytes.length>3&&bytes[0]==(byte)255&&bytes[1]==(byte)216&&bytes[2]==(byte)255)return new Binary(bytes,"image/jpeg","jpg");
        throw new IOException("服务未返回 PNG 或 JPEG 图像。");
    }
    static byte[] file(File path,int limit,Token token)throws IOException{try(InputStream in=new FileInputStream(path);ByteArrayOutputStream out=new ByteArrayOutputStream()){copy(in,out,limit,token);return out.toByteArray();}}
    static long copy(InputStream in,OutputStream out,int limit,LocalAgentRunner.Cancellation token)throws IOException{byte[] buffer=new byte[16384];long count=0;for(int n;(n=in.read(buffer))>=0;){token.throwIfCancelled();count+=n;if(count>limit)throw new IOException("文件超过本次处理上限。");out.write(buffer,0,n);}token.throwIfCancelled();return count;}
    private static String audioName(String mime)throws IOException{
        switch(mime){case"audio/mpeg":case"audio/mp3":return"selected.mp3";case"audio/wav":case"audio/x-wav":return"selected.wav";case"audio/mp4":case"audio/x-m4a":return"selected.m4a";case"audio/webm":return"selected.webm";case"audio/ogg":return"selected.ogg";case"audio/flac":return"selected.flac";default:throw new IOException("请选 MP3、WAV、M4A、WebM、OGG 或 FLAC 录音。");}
    }
}
