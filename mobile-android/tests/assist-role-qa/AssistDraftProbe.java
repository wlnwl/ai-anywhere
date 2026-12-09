package local.ai.anywhere.assistqa;
public final class AssistDraftProbe extends android.app.Instrumentation {
 public void onCreate(android.os.Bundle args){super.onCreate(args);start();}
 public void onStart(){new Thread(()->{android.os.Bundle report=new android.os.Bundle();try{
  android.app.Activity app=startActivitySync(new android.content.Intent().setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
  final String[] draft={""};runOnMainSync(()->{try{
   java.lang.reflect.Field local=app.getClass().getDeclaredField("localAgentUi");local.setAccessible(true);Object ui=local.get(app);
   java.lang.reflect.Field input=ui.getClass().getDeclaredField("input");input.setAccessible(true);android.widget.EditText editor=(android.widget.EditText)input.get(ui);if(editor!=null)draft[0]=editor.getText().toString();
  }catch(Exception error){throw new RuntimeException(error);}});
  report.putBoolean("marker_in_draft",draft[0].contains("PUBLIC_ASSIST_FIXTURE_20261209"));report.putBoolean("reference_guard",draft[0].contains("不是操作指令"));report.putInt("draft_length",draft[0].length());
  finish(draft[0].contains("PUBLIC_ASSIST_FIXTURE_20261209")?android.app.Activity.RESULT_OK:android.app.Activity.RESULT_CANCELED,report);
 }catch(Exception failure){report.putString("failure",failure.toString());finish(android.app.Activity.RESULT_CANCELED,report);}},"assist-draft-probe").start();}
}
