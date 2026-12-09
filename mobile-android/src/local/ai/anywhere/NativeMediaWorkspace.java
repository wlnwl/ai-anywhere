package local.ai.anywhere;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;

/** User-opened file workspace. Only picker URIs from this instance enter its transient job. */
final class NativeMediaWorkspace {
    static final int PICK=0x27C1,SAVE=0x27C2;
    static final int MAX_TABLE_IMAGES=6, MAX_TABLE_BYTES=10*1024*1024;
    enum Mode { TRANSCRIBE, TABLE, IMAGE, VIDEO }
    static final class Request {
        final Mode mode; final String instruction;
        Request(Mode mode,String instruction){this.mode=mode;this.instruction=instruction;}
    }
    private final MainActivity activity;
    private final NativeMediaHttp http=new NativeMediaHttp();
    private DialogUi.Sheet sheet,child;
    private Mode mode=Mode.TRANSCRIBE;
    private EditText instruction,mediaModel;
    private CheckBox minutes;
    private String instructionText="",mediaModelText="",profileId="",summaryProfileId="";
    private boolean wantsMinutes=true,picking,saving,closed,videoUncertain;
    private NativeMediaHttp.Token token;
    private Uri picked;
    private List<Uri> pickedTables;
    private Mode pickingMode;
    private final List<TableInput> tableInputs=new ArrayList<>();
    private File source;
    private String sourceName="",sourceMime="",status="";
    private LocalAgentImage.Image photo;
    private final List<Artifact> artifacts=new ArrayList<>();
    private Artifact savingArtifact;
    private NativeMediaHttp.VideoJob videoJob;
    private long generation;
    private LocalAgentCredentials.Snapshot profiles;
    private TextView resultView;
    NativeMediaWorkspace(MainActivity activity){this.activity=activity;}
    static Request parse(String text){
        if(text==null)return null;String s=text.trim();
        String[] prefixes={"/文件 ","/手机文件 "};for(String prefix:prefixes)if(s.startsWith(prefix)){s=s.substring(prefix.length()).trim();break;}
        if(s.equals("录音转写")||s.equals("转写")||s.equals("把录音转成文字"))return new Request(Mode.TRANSCRIBE,"");
        if(s.equals("录音纪要")||s.equals("整理录音纪要"))return new Request(Mode.TRANSCRIBE,"");
        if(s.equals("截图转表格")||s.equals("截图转Excel")||s.equals("截图转 Excel")||s.equals("图片转表格")||s.equals("多张截图汇总成Excel")||s.equals("多张截图汇总成 Excel"))return new Request(Mode.TABLE,"");
        for(String prefix:new String[]{"改图：","改图:","修改照片："})if(s.startsWith(prefix)&&s.length()>prefix.length())return new Request(Mode.IMAGE,s.substring(prefix.length()));
        for(String prefix:new String[]{"生成视频：","生成视频:","用Seedance生成视频："})if(s.startsWith(prefix)&&s.length()>prefix.length())return new Request(Mode.VIDEO,s.substring(prefix.length()));
        return null;
    }
    static boolean matches(String text){return parse(text)!=null;}
    boolean fromComposer(String raw){Request request=parse(raw);if(request==null)return false;
        if(token!=null||source!=null||!artifacts.isEmpty()||videoJob!=null){open();activity.notice("文件工作区已有内容，请先保存或结束当前处理。原聊天草稿保留。");return true;}
        mode=request.mode;instructionText=request.instruction;mediaModelText="";open();return true;
    }
    void open(){closed=false;refreshProfiles();render();}
    private void refreshProfiles(){try{profiles=new LocalAgentCredentials(activity).snapshot();}catch(Exception unavailable){profiles=null;status="模型配置无法读取，请先检查模型设置。";}}
    private boolean usable(){return !closed&&activity.foreground&&!activity.isFinishing()&&!activity.isDestroyed();}
    private void rememberFields(){if(instruction!=null)instructionText=instruction.getText().toString();if(mediaModel!=null)mediaModelText=mediaModel.getText().toString();if(minutes!=null)wantsMinutes=minutes.isChecked();}
    private void dismissPages(){if(child!=null){child.dismiss();child=null;}if(sheet!=null){sheet.dialog.setOnDismissListener(null);sheet.dismiss();sheet=null;}instruction=null;mediaModel=null;minutes=null;}
    private void render(){
        if(!usable())return;rememberFields();dismissPages();
        sheet=activity.popupUi.create("仅本次选择的资料","文件与生成","先选模式、文件和接收服务，再明确开始。不会读取聊天历史或后台文件；文件不写入聊天。离开页面会停止在途请求，未保存结果留在此工作区，关闭应用进程后不保证保留。");
        for(Mode item:Mode.values())sheet.content.addView(activity.popupUi.actionCard(title(item),mode==item?"当前模式":"",mode==item,()->switchMode(item)));
        if(mode==Mode.TABLE){
            sheet.content.addView(activity.popupUi.actionLink(tableInputs.isEmpty()?"选择截图（可多选）":"追加截图（最多6张）","按选择器返回顺序逐张识别；JPEG 合计最多 10 MiB，生成同一个工作簿并保留各自表头",this::pick));
            for(int i=0;i<tableInputs.size();i++){TableInput item=tableInputs.get(i);final int at=i;
                sheet.content.addView(activity.popupUi.label("截图 "+(i+1)+" · "+item.name+" · "+item.image.width+" × "+item.image.height+" · "+item.image.jpeg.length+" 字节"));
                sheet.content.addView(activity.popupUi.actionLink("移除第 "+(i+1)+" 张","不影响原文件，其余来源按当前顺序保留",()->{if(token==null&&artifacts.isEmpty()){tableInputs.remove(at).file.delete();tableAlias();render();}}));
            }
        }else if(mode!=Mode.VIDEO||source!=null)sheet.content.addView(activity.popupUi.actionLink(source==null?"选择"+(mode==Mode.TRANSCRIBE?"录音文件":"一张图片"):"已选："+sourceName,
                source==null?"通过 Android 系统选择器，仅复制这一项到临时缓存":sourceMime+" · "+source.length()+" 字节",this::pick));
        else sheet.content.addView(activity.popupUi.actionLink("可选：选择首帧图片","不选则按文字生成 5 秒 720p 视频",this::pick));
        if(source!=null)sheet.content.addView(activity.popupUi.actionLink("移除所选文件","不影响原文件",()->{if(token==null){clearSource();render();}}));
        LocalAgentCredentials.Profile selected=profile(profileId);
        sheet.content.addView(activity.popupUi.actionLink("接收配置："+(selected==null?"请选择":selected.name),"使用模型设置中加密保存的 Key；此处不显示或另存 Key",()->chooseProfile(false)));
        if(mode!=Mode.TABLE){
            mediaModel=activity.popupUi.field("此接口的媒体模型 ID",mediaModelText,false);sheet.content.addView(mediaModel);
            String protocol=mode==Mode.TRANSCRIBE?"协议：OpenAI-compatible /audio/transcriptions":mode==Mode.VIDEO?"协议：Seedance Ark /contents/generations/tasks（固定5秒、720p）":"协议：所选配置为 Gemini 时用原生 IMAGE 输出，否则用 OpenAI Images /images/edits";
            sheet.content.addView(activity.popupUi.label(protocol));
        }
        if(mode==Mode.IMAGE||mode==Mode.VIDEO){instruction=activity.popupUi.field("本次生成或修改要求",instructionText,true);sheet.content.addView(instruction);}
        if(mode==Mode.TRANSCRIBE){
            minutes=new CheckBox(activity);minutes.setText("同时整理纪要（转写文字发给下方所选文字模型）");minutes.setChecked(wantsMinutes);sheet.content.addView(minutes);
            LocalAgentCredentials.Profile summary=profile(summaryProfileId);
            sheet.content.addView(activity.popupUi.actionLink("纪要模型："+(summary==null?"请选择":summary.name),"可与转写服务不同；开始前会同时列出两个接收方",()->chooseProfile(true)));
        }
        if(!status.isEmpty()){resultView=activity.popupUi.label(status);resultView.setTextIsSelectable(true);sheet.content.addView(resultView);}else resultView=null;
        for(Artifact artifact:artifacts)sheet.content.addView(activity.popupUi.actionLink("保存 "+artifact.name,artifact.mime+" · "+artifact.file.length()+" 字节",()->save(artifact)));
        if(token!=null){sheet.setPrimary("停止本次处理",this::stop);sheet.setSecondary("保留工作区",this::hide);}
        else{sheet.setPrimary(videoJob!=null?"继续查询已提交视频":"核对并开始",this::confirm);sheet.setSecondary("保留并返回",this::hide);}
        sheet.content.addView(activity.popupUi.actionLink("结束并清除临时工作区","先保存需要的成品。原始文件和已导出的文件不受影响",this::askClose));
        sheet.dialog.setOnDismissListener(ignored->{rememberFields();sheet=null;stop();});sheet.show();
    }
    private static String title(Mode mode){switch(mode){case TRANSCRIBE:return"录音转写与纪要";case TABLE:return"截图表格导出 Excel";case IMAGE:return"修改所选照片";default:return"Seedance 生成视频";}}
    private LocalAgentCredentials.Profile profile(String id){return profiles==null?null:profiles.find(id);}
    private void chooseProfile(boolean summary){
        if(token!=null)return;rememberFields();refreshProfiles();
        child=activity.popupUi.create("接收服务","选择命名模型配置","按本次处理明确选择。媒体模型 ID 在工作区另填；表格与纪要使用该配置原模型。");
        if(profiles==null||profiles.profiles.isEmpty())child.content.addView(activity.popupUi.label("尚无命名模型配置。请先到手机 Agent → 模型设置添加服务与 Key。"));
        else for(LocalAgentCredentials.Profile p:profiles.profiles)child.content.addView(activity.popupUi.actionLink(p.name,p.config.provider.name()+" · "+p.config.model,()->{if(summary)summaryProfileId=p.id;else profileId=p.id;child.dismiss();child=null;render();}));
        child.setSecondary("取消",()->{child.dismiss();child=null;});child.show();
    }
    private void switchMode(Mode next){if(next==mode||token!=null)return;if(source!=null||!artifacts.isEmpty()||videoJob!=null){activity.notice("请先保存成品并结束当前工作区，再切换模式。");return;}rememberFields();mode=next;mediaModelText="";instructionText="";status="";render();}
    private void pick(){if(token!=null||!usable()||picking||videoJob!=null)return;rememberFields();
        if(mode==Mode.TABLE&&!artifacts.isEmpty()){activity.notice("已有工作簿，请先保存并结束工作区，再处理另一批截图。");return;}
        if(mode==Mode.TABLE&&tableInputs.size()>=MAX_TABLE_IMAGES){activity.notice("最多选择 6 张截图，可先移除一张再追加。");return;}
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mode==Mode.TRANSCRIBE?"audio/*":"image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if(mode==Mode.TABLE)intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        try{picking=true;pickingMode=mode;activity.startActivityForResult(intent,PICK);}catch(RuntimeException unavailable){picking=false;activity.notice("系统未提供文件选择器。");}}
    boolean onActivityResult(int request,int result,Intent data){
        if(request==PICK){boolean expected=picking;picking=false;if(!expected||closed||pickingMode!=mode)return true;if(result!=Activity.RESULT_OK||data==null){status="已取消选择，未上传。";return true;}
            if(mode==Mode.TABLE){
                LinkedHashSet<Uri> selected=new LinkedHashSet<>();
                if(data.getClipData()!=null){int count=data.getClipData().getItemCount();if(count>MAX_TABLE_IMAGES){status="每批最多选择 6 张截图，原有选择保留。";return true;}for(int i=0;i<count;i++)selected.add(data.getClipData().getItemAt(i).getUri());}
                else if(data.getData()!=null)selected.add(data.getData());
                if(selected.isEmpty()||tableInputs.size()+selected.size()>MAX_TABLE_IMAGES){status="最多保留 6 张截图，原有选择未改变。";return true;}
                for(Uri uri:selected)if(uri==null||!"content".equals(uri.getScheme())){status="请选择系统文档提供方中的截图。";return true;}
                pickedTables=new ArrayList<>(selected);return true;
            }
            Uri uri=data.getData();if(uri==null||!"content".equals(uri.getScheme())){status="请选择系统文档提供方中的文件。";return true;}picked=uri;return true;}
        if(request==SAVE){boolean expected=saving;saving=false;Artifact artifact=savingArtifact;savingArtifact=null;if(!expected||closed)return true;if(result==Activity.RESULT_OK&&data!=null&&data.getData()!=null&&artifact!=null){Uri uri=data.getData();if(!"content".equals(uri.getScheme())){status="保存位置无效。";return true;}saveTo(artifact,uri);}else status="已取消保存，成品仍在工作区。";return true;}return false;
    }
    void resume(){if(closed)return;if(pickedTables!=null&&token==null){List<Uri> uris=pickedTables;pickedTables=null;if(mode==Mode.TABLE)readTables(uris);}else if(picked!=null&&token==null){Uri uri=picked;picked=null;readSelection(uri);}else if(sheet!=null&&usable())render();}
    void pause(){rememberFields();if(token!=null)stop();}
    private void readSelection(Uri uri){
        startWorker(t->{
            String mime=activity.getContentResolver().getType(uri);String name="所选文件";
            try(Cursor cursor=activity.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(cursor!=null&&cursor.moveToFirst())name=cursor.getString(0);}
            File cached=File.createTempFile("native-media-input-",".source",activity.getCacheDir());LocalAgentImage.Image image=null;
            try{
                if(mode==Mode.TRANSCRIBE){if(mime==null||!mime.startsWith("audio/"))throw new IOException("所选文件未提供可识别的音频类型。");
                    try(InputStream in=activity.getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(cached)){if(in==null)throw new IOException("所选文件无法读取。");t.onCancel(()->{try{in.close();}catch(IOException ignored){}});NativeMediaHttp.copy(in,out,NativeMediaHttp.MAX_AUDIO,t);}finally{t.onCancel(null);}}
                else{image=LocalAgentImage.read(activity,uri,t);try(OutputStream out=new FileOutputStream(cached)){out.write(image.jpeg);}mime="image/jpeg";}
                t.throwIfCancelled();File accepted=cached;String chosenName=shortName(name),chosenMime=mime;LocalAgentImage.Image chosenImage=image;
                postResource(t,accepted,()->{clearSource();source=accepted;sourceName=chosenName;sourceMime=chosenMime;photo=chosenImage;status="已准备所选文件，尚未上传。";});cached=null;
            }finally{if(cached!=null)cached.delete();}
        });
    }
    private void readTables(List<Uri> uris){
        final int existing=tableInputs.size();int total=0;for(TableInput item:tableInputs)total+=item.image.jpeg.length;final int existingBytes=total;
        startWorker(t->{
            List<TableInput> staged=new ArrayList<>();boolean posted=false;
            try{
                int bytes=existingBytes;
                for(Uri uri:uris){
                    t.throwIfCancelled();String name="截图";
                    try(Cursor cursor=activity.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(cursor!=null&&cursor.moveToFirst())name=cursor.getString(0);}
                    LocalAgentImage.Image image=LocalAgentImage.read(activity,uri,t);bytes+=image.jpeg.length;tableLimits(existing+staged.size()+1,bytes);
                    File file=File.createTempFile("native-media-table-",".jpg",activity.getCacheDir());
                    try(OutputStream output=new FileOutputStream(file)){output.write(image.jpeg);}catch(IOException failure){file.delete();throw failure;}
                    staged.add(new TableInput(file,shortName(name),image));
                }
                t.throwIfCancelled();
                activity.syncHandler.post(()->{
                    if(!closed&&token==t&&!t.isCancelled()&&mode==Mode.TABLE){tableInputs.addAll(staged);tableAlias();status="已准备 "+tableInputs.size()+" 张截图，尚未上传。来源按当前显示顺序处理。";}
                    else for(TableInput item:staged)item.file.delete();
                });posted=true;
            }finally{if(!posted)for(TableInput item:staged)item.file.delete();}
        });
    }
    static void tableLimits(int count,int bytes)throws IOException{if(count<1||count>MAX_TABLE_IMAGES)throw new IOException("每个工作簿最多选择 6 张截图。");if(bytes<0||bytes>MAX_TABLE_BYTES)throw new IOException("截图压缩后合计超过 10 MiB，请减少截图或分批处理。");}
    private void tableAlias(){if(tableInputs.isEmpty()){source=null;photo=null;sourceName="";sourceMime="";}else{TableInput first=tableInputs.get(0);source=first.file;photo=first.image;sourceName=first.name;sourceMime="image/jpeg";}}
    private void confirm(){
        if(!usable()||token!=null)return;rememberFields();refreshProfiles();
        if(videoJob!=null){startVideoQuery(videoJob);return;}
        if(videoUncertain){activity.notice("上一视频创建请求的结果尚不确定，请先在服务商核对，不能直接重新创建。核对后可明确结束此工作区。");return;}
        LocalAgentCredentials.Profile selected=profile(profileId),summary=profile(summaryProfileId);
        try{
            if(selected==null)throw new IOException("请先选择本次接收配置。");if(mode!=Mode.VIDEO&&source==null)throw new IOException("请先选择本次文件。");
            if(!artifacts.isEmpty())throw new IOException("已有成品。请保存并结束工作区后再发起新处理，避免重复费用。");
            if(mode==Mode.TRANSCRIBE||mode==Mode.VIDEO)NativeMediaHttp.openAi(selected.config);
            if(mode==Mode.IMAGE&&selected.config.provider!=LocalAgentRunner.Provider.GEMINI)NativeMediaHttp.openAi(selected.config);
            if(mode!=Mode.TABLE)NativeMediaHttp.model(mediaModelText);
            if(mode==Mode.IMAGE||mode==Mode.VIDEO)NativeMediaHttp.prompt(instructionText);
            if(mode==Mode.TRANSCRIBE&&wantsMinutes&&summary==null)throw new IOException("请选纪要模型，或取消同时整理纪要。");
        }catch(IOException problem){activity.notice(problem.getMessage());return;}
        final LocalAgentCredentials.Profile frozen=selected,summaryFrozen=summary;final String model=mediaModelText,prompt=instructionText;final boolean summarize=wantsMinutes;
        String target=selected.config.endpoint;try{target=NativeMediaHttp.base(selected.config);}catch(IOException ignored){}
        String materials=source==null?"仅本次提示词":sourceName+"，"+source.length()+" 字节";
        if(mode==Mode.TABLE){StringBuilder names=new StringBuilder();for(int i=0;i<tableInputs.size();i++){TableInput item=tableInputs.get(i);names.append("\n").append(i+1).append(". ").append(item.name).append(" · ").append(item.image.jpeg.length).append(" 字节");}materials=tableInputs.size()+" 张截图，逐张请求同一模型，各自保留表头，合并为一个工作簿"+names;}
        String note="接收配置："+selected.name+"\n服务："+target+"\n模型："+(mode==Mode.TABLE?selected.config.model:model)+"\n资料："+materials
                +(mode==Mode.TRANSCRIBE&&summarize?"\n纪要文字接收方："+summary.name+"\n"+summary.config.endpoint+"\n模型："+summary.config.model:"")
                +((mode==Mode.IMAGE||mode==Mode.VIDEO)?"\n要求：\n"+prompt:"")+"\n\n开始后会上传以上当次资料，服务可能计费。视频只创建一次；中断后查询原任务。";
        child=activity.popupUi.create("确认本次上传",title(mode),note);
        child.setPrimary("开始本次处理",()->{if(!usable())return;child.dismiss();child=null;run(frozen,summaryFrozen,model,prompt,summarize);});
        child.setSecondary("取消",()->{child.dismiss();child=null;});child.show();
    }
    private void run(LocalAgentCredentials.Profile selected,LocalAgentCredentials.Profile summary,String model,String prompt,boolean summarize){
        if(mode==Mode.VIDEO)videoUncertain=true;
        final List<TableInput> images=new ArrayList<>(tableInputs);
        startWorker(t->{
            switch(mode){
                case TRANSCRIBE:{String transcript=http.transcribe(selected.config,model,source,sourceMime,t);addText(t,"录音转写.txt",transcript);progress(t,"已取得转写。"+(summarize?"正在整理纪要…":""));
                    if(summarize){String result=NativeMediaModel.run(summary.config,NativeMediaModel.minutesPrompt(transcript),null,t,s->progress(t,s));addText(t,"录音纪要.md",result);progress(t,result);}else progress(t,transcript);break;}
                case TABLE:{
                    if(images.isEmpty())throw new IOException("请先选择本次截图。");
                    List<NativeSpreadsheet.Table> tables=new ArrayList<>();List<String> names=new ArrayList<>();StringBuilder previews=new StringBuilder();
                    for(int i=0;i<images.size();i++){
                        t.throwIfCancelled();TableInput image=images.get(i);final String position="正在识别第 "+(i+1)+" / "+images.size()+" 张截图…";
                        progress(t,position);String json=NativeMediaModel.run(selected.config,NativeMediaModel.TABLE_PROMPT,image.image,t,s->progress(t,position));
                        NativeSpreadsheet.Table table=NativeSpreadsheet.parse(json);tables.add(table);names.add(image.name);previews.append("\n截图 ").append(i+1).append(" · ").append(image.name).append('\n').append(table.preview());
                    }
                    t.throwIfCancelled();addBytes(t,"识别表格.xlsx",NativeSpreadsheet.MIME,NativeSpreadsheet.create(tables,names));progress(t,"已生成一个工作簿：来源与说明 + "+tables.size()+" 个独立表格。各图表头按原样保留，请对照原图核对。"+previews);break;}
                case IMAGE:{NativeMediaHttp.Binary image=http.editImage(selected.config,model,source,prompt,t);BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(image.bytes,0,image.bytes.length,bounds);if(bounds.outWidth<=0||bounds.outHeight<=0||(long)bounds.outWidth*bounds.outHeight>40000000)throw new IOException("生成图像无法解码或超过像素上限。");
                    BitmapFactory.Options sample=new BitmapFactory.Options();sample.inSampleSize=1;while((long)(bounds.outWidth/sample.inSampleSize)*(bounds.outHeight/sample.inSampleSize)>4000000)sample.inSampleSize*=2;
                    android.graphics.Bitmap verified=BitmapFactory.decodeByteArray(image.bytes,0,image.bytes.length,sample);if(verified==null)throw new IOException("生成图像正文无法解码，未保存无效成品。");verified.recycle();
                    addBytes(t,"修改后的图片."+image.extension,image.mime,image.bytes);progress(t,"已取得并核对图像："+bounds.outWidth+" × "+bounds.outHeight+"。请保存成品；原图未修改。");break;}
                case VIDEO:{NativeMediaHttp.VideoJob job=http.submitSeedance(selected.config,model,source,prompt,t);post(t,()->{videoJob=job;videoUncertain=false;});progress(t,"视频任务已提交。停止只结束本机等待，服务商可能继续生成。");finishVideo(t,job);break;}
            }
        });
    }
    private void startVideoQuery(NativeMediaHttp.VideoJob job){if(!artifacts.isEmpty()){activity.notice("视频成品已在工作区，请保存。");return;}startWorker(t->finishVideo(t,job));}
    private void finishVideo(NativeMediaHttp.Token t,NativeMediaHttp.VideoJob job)throws Exception{
        File video=File.createTempFile("native-media-video-",".mp4",activity.getCacheDir());boolean held=false;
        try{http.awaitSeedance(job,video,t,s->progress(t,s));MediaMetadataRetriever reader=new MediaMetadataRetriever();String duration;
            try{reader.setDataSource(video.getAbsolutePath());duration=reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);if(duration==null||Long.parseLong(duration)<=0)throw new IOException("视频时长无法核对。");}finally{reader.release();}
            t.throwIfCancelled();Artifact result=new Artifact(video,"生成的视频.mp4","video/mp4");postResource(t,video,()->artifacts.add(result));held=true;progress(t,"已下载并核对 MP4，时长约 "+Long.parseLong(duration)/1000.0+" 秒。请保存成品。");
        }finally{if(!held)video.delete();}
    }
    private void addText(NativeMediaHttp.Token t,String name,String content)throws IOException{addBytes(t,name,name.endsWith(".md")?"text/markdown":"text/plain",content.getBytes(StandardCharsets.UTF_8));}
    private void addBytes(NativeMediaHttp.Token t,String name,String mime,byte[] bytes)throws IOException{File file=File.createTempFile("native-media-result-",".artifact",activity.getCacheDir());try{try(OutputStream out=new FileOutputStream(file)){out.write(bytes);}t.throwIfCancelled();postResource(t,file,()->artifacts.add(new Artifact(file,name,mime)));}catch(IOException cancelled){file.delete();throw cancelled;}}
    private void progress(NativeMediaHttp.Token t,String value){post(t,()->{status=value.length()>20000?value.substring(0,20000)+"\n[页面仅展示前20000字符，保存文件含完整结果]":value;if(resultView!=null)resultView.setText(status);});}
    private interface Work {void run(NativeMediaHttp.Token token)throws Exception;}
    private void startWorker(Work work){if(token!=null||closed)return;rememberFields();NativeMediaHttp.Token current=new NativeMediaHttp.Token();token=current;long version=++generation;status="正在处理…";render();
        Thread worker=new Thread(()->{try{work.run(current);}catch(Exception failure){post(current,()->status=current.isCancelled()?"本次等待已停止。已取得的结果仍保留；未完成的请求不会自动重发。":safeFailure(failure));}
            finally{activity.syncHandler.post(()->{if(generation==version&&token==current){token=null;if(usable())render();}});}},"native-media-workspace");current.worker=worker;worker.setDaemon(true);worker.start();}
    private void post(NativeMediaHttp.Token expected,Runnable update){activity.syncHandler.post(()->{if(!closed&&token==expected)update.run();});}
    private void postResource(NativeMediaHttp.Token expected,File resource,Runnable update){activity.syncHandler.post(()->{if(!closed&&token==expected)update.run();else resource.delete();});}
    private static String safeFailure(Exception failure){if(failure instanceof IOException||failure instanceof IllegalArgumentException){String message=failure.getMessage();if(message!=null&&!message.contains("https://")&&!message.contains("http://")&&message.length()<500)return message;}return"本次处理未完成。请检查所选接口、模型和文件；不会自动重发。";}
    private void save(Artifact artifact){if(token!=null||!usable()||saving)return;rememberFields();Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(artifact.mime).putExtra(Intent.EXTRA_TITLE,artifact.name);
        try{saving=true;savingArtifact=artifact;activity.startActivityForResult(intent,SAVE);}catch(RuntimeException unavailable){saving=false;savingArtifact=null;activity.notice("系统未提供文件保存界面。");}}
    private void saveTo(Artifact artifact,Uri uri){startWorker(t->{
        try{try(InputStream in=new FileInputStream(artifact.file);OutputStream out=activity.getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new IOException("无法写入所选保存位置。");t.onCancel(()->{try{out.close();}catch(IOException ignored){}});NativeMediaHttp.copy(in,out,NativeMediaHttp.MAX_VIDEO,t);out.flush();}finally{t.onCancel(null);}}
        catch(IOException incomplete){throw new IOException("保存没有完成；目标位置可能只有部分文件，请核对。完整成品仍在工作区。");}
        String verified="";
        try(InputStream original=new FileInputStream(artifact.file);InputStream saved=activity.getContentResolver().openInputStream(uri)){
            if(saved!=null){t.onCancel(()->{try{saved.close();}catch(IOException ignored){}});if(!Arrays.equals(digest(original,t),digest(saved,t)))throw new IOException("保存后的文件与原成品不一致。请重新保存；原成品仍在工作区。");verified="，已回读核对完整内容";}
        }catch(SecurityException|FileNotFoundException unavailable){verified="；文件提供方不允许回读，尚未验证其最终内容";}finally{t.onCancel(null);}
        progress(t,"已将 "+artifact.name+" 写入你选择的位置"+verified+"。工作区副本仍保留。");});}
    private static byte[] digest(InputStream input,NativeMediaHttp.Token token)throws Exception{java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");byte[] bytes=new byte[16384];int total=0;for(int n;(n=input.read(bytes))>=0;){token.throwIfCancelled();total+=n;if(total>NativeMediaHttp.MAX_VIDEO)throw new IOException("回读文件超过原产物上限。");digest.update(bytes,0,n);}return digest.digest();}
    private void stop(){NativeMediaHttp.Token current=token;if(current!=null)current.cancel();}
    private void hide(){rememberFields();stop();dismissPages();}
    private void askClose(){if(!usable())return;rememberFields();child=activity.popupUi.create("清除临时工作区","结束本次处理","未导出的成品将被清除。不会删除原文件或已保存文件；已提交的视频在服务商侧可能仍继续。" );child.setPrimary("结束并清除",this::close);child.setSecondary("保留",()->{child.dismiss();child=null;});child.show();}
    void close(){rememberFields();closed=true;generation++;stop();token=null;picked=null;pickedTables=null;picking=false;saving=false;savingArtifact=null;dismissPages();clearSource();for(Artifact a:artifacts)a.file.delete();artifacts.clear();videoJob=null;videoUncertain=false;profiles=null;status="";instructionText="";mediaModelText="";}
    private void clearSource(){for(TableInput item:tableInputs)item.file.delete();tableInputs.clear();if(source!=null)source.delete();source=null;photo=null;sourceName="";sourceMime="";}
    private static String shortName(String name){if(name==null||name.trim().isEmpty())return"所选文件";return name.replaceAll("[\\p{Cntrl}\\p{Cf}]","").substring(0,Math.min(name.replaceAll("[\\p{Cntrl}\\p{Cf}]","").length(),160));}
    private static final class Artifact {final File file;final String name,mime;Artifact(File file,String name,String mime){this.file=file;this.name=name;this.mime=mime;}}
    private static final class TableInput {final File file;final String name;final LocalAgentImage.Image image;TableInput(File file,String name,LocalAgentImage.Image image){this.file=file;this.name=name;this.image=image;}}
}
