import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { execFileSync } from 'node:child_process';

// Exercise the actual Android click-handler body with narrow UI/transport substitutes.
// This is routing coverage, not a claim of Android UI or Mika device execution.
const base = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const source = readFileSync(resolve(base, 'src/local/ai/anywhere/MainActivity.java'), 'utf8').replace(/\r\n/g, '\n');
const marker = 'sheet.setPrimary("创建并发送", () -> {';
const start = source.indexOf(marker);
const end = source.indexOf('\n   });\n   sheet.show();', start);
if (start < 0 || end < 0 || source.indexOf(marker, start + marker.length) >= 0) throw new Error('New-session handler must be unambiguous');
const body = source.slice(start + marker.length, end);
const output = resolve(base, 'out/mika-api-tests');
mkdirSync(output, { recursive: true });
const harness = `package local.ai.anywhere;
import java.util.*;
import java.util.function.*;
public final class NewSessionMikaRoutingTest {
  boolean ready=true; int generation=4; String selectedDeviceId="device-a", newSessionRequestId="";
  Sheet sheet=new Sheet(); Field cwdField=new Field("D:/project"), promptField=new Field("/Mika 打开时钟并查看闹钟");
  String[] selectedMode={null}; Control mikaControl=new Control(); int remoteCalls; String remoteText="";
  void endComputerDiagnostic() {}
  String beginComputerDiagnostic(String scope,String text) { return "diagnostic:"+text; }
  void createSessionFromPrompt(Sheet ignored,String cwd,String wire,String mode) { remoteCalls++; remoteText=wire; newSessionRequestId="created"; }
  void click() { ${body} }
  static class Field { String text; Field(String s){text=s;} String getText(){return text;} void requestFocus(){} }
  static class Sheet { Dialog dialog=new Dialog(); String error=""; void setError(String s){error=s;} }
  static class Dialog { boolean showing=true; boolean isShowing(){return showing;} }
  static class MikaAppControl { static boolean matches(String s){return MikaTaskApi.isUserCommand(s);} }
  static class ChatDiagnosticSession { static boolean matches(String s){return s.contains("卡顿");} }
  static class Control { int calls; String text, action; BooleanSupplier current; Consumer<String> send;
    void prepare(String t,BooleanSupplier c,Consumer<String> s,String a){calls++;text=t;current=c;send=s;action=a;} }
  static int assertions;
  static void check(boolean value,String why){if(!value)throw new AssertionError(why);assertions++;}
  public static void main(String[] args){
    NewSessionMikaRoutingTest test=new NewSessionMikaRoutingTest(); test.click();
    check(test.mikaControl.calls==1 && test.remoteCalls==0,"Mika user target must not go to turn.start");
    check(test.mikaControl.current.getAsBoolean(),"current new-session draft accepted");
    check(test.mikaControl.action.equals("用任务状态创建会话"),"accurate result action");
    check(test.promptField.text.equals("/Mika 打开时钟并查看闹钟") && test.sheet.dialog.showing,"cancel/no callback retains draft");
    test.mikaControl.send.accept("fixed task status");
    check(test.remoteCalls==1 && test.remoteText.equals("fixed task status"),"only user-approved result creates remote chat");
    test.mikaControl.send.accept("duplicate"); check(test.remoteCalls==1,"creation callback cannot double-send");
    for(int change=0;change<7;change++){
      NewSessionMikaRoutingTest stale=new NewSessionMikaRoutingTest(); stale.click();
      if(change==0)stale.generation++; if(change==1)stale.selectedDeviceId="device-b";
      if(change==2)stale.promptField.text="new draft"; if(change==3)stale.cwdField.text="D:/other";
      if(change==4)stale.sheet.dialog.showing=false; if(change==5)stale.ready=false; if(change==6)stale.selectedMode[0]="full";
      stale.mikaControl.send.accept("status");check(stale.remoteCalls==0,"stale connection/sheet/fields never send");
    }
    NewSessionMikaRoutingTest normal=new NewSessionMikaRoutingTest(); normal.promptField.text="ordinary question";normal.click();
    check(normal.mikaControl.calls==0 && normal.remoteText.equals("ordinary question"),"ordinary initial message unchanged");
    NewSessionMikaRoutingTest diagnostic=new NewSessionMikaRoutingTest(); diagnostic.promptField.text="手机卡顿";diagnostic.click();
    check(diagnostic.remoteText.equals("diagnostic:手机卡顿"),"ordinary diagnostic creation unchanged");
    NewSessionMikaRoutingTest priority=new NewSessionMikaRoutingTest();priority.promptField.text="/Mika 查看手机卡顿设置";priority.click();
    check(priority.mikaControl.calls==1 && priority.remoteCalls==0,"explicit Mika takes priority over natural diagnosis");
    NewSessionMikaRoutingTest settings=new NewSessionMikaRoutingTest();settings.promptField.text="/Mika";settings.click();
    check(settings.mikaControl.calls==1 && settings.remoteCalls==0,"settings shortcut never sent remotely");
    System.out.println("NewSessionMikaRoutingTest: "+assertions+" assertions passed (actual handler body, UI substitutes)");
  }
}`;
const file = resolve(output, 'NewSessionMikaRoutingTest.java');
writeFileSync(file, harness);
const javaHome = process.argv[2] || 'C:/Program Files/Java/jdk-21';
execFileSync(resolve(javaHome, 'bin/javac.exe'), ['-encoding', 'UTF-8', '-cp', output, '-d', output, file], { stdio: 'inherit' });
execFileSync(resolve(javaHome, 'bin/java.exe'), ['-cp', output, 'local.ai.anywhere.NewSessionMikaRoutingTest'], { stdio: 'inherit' });
