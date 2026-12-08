package local.ai.anywhere;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Real calendar/JSON/disk tests, using fictional reminders only; never schedules an Android alarm. */
public final class LocalAgentRecurringReminderTest {
    private static int checks;
    private interface Checked { void run() throws Exception; }
    private static void check(boolean value, String why) { checks++; if (!value) throw new AssertionError(why); }
    private static void rejects(Checked action) throws Exception {
        checks++; try { action.run(); throw new AssertionError("Expected rejection"); }
        catch (IllegalArgumentException | IllegalStateException expected) {}
    }
    private static long at(String date) { return Instant.parse(date).toEpochMilli(); }
    private static long local(String date, String zone) { return LocalDateTime.parse(date).atZone(ZoneId.of(zone)).toInstant().toEpochMilli(); }
    private static long next(String rule, String time, String zone, int day, String after) {
        return LocalAgentReminderPlan.next(rule,time,zone,day,at(after));
    }
    public static void main(String[] args) throws Exception {
        check(next("daily","09:00","Asia/Shanghai",0,"2026-12-09T00:00:00Z") == at("2026-12-09T01:00:00Z"), "Future clock today");
        check(next("daily","09:00","Asia/Shanghai",0,"2026-12-09T01:00:00Z") == at("2026-12-10T01:00:00Z"), "Strictly after current occurrence");
        check(next("weekdays","09:00","UTC",0,"2026-12-11T09:00:00Z") == at("2026-12-14T09:00:00Z"), "Friday advances to Monday");
        check(next("weekdays","09:00","UTC",0,"2026-12-12T08:00:00Z") == at("2026-12-14T09:00:00Z"), "Weekend creation skips Saturday/Sunday");
        check(next("weekly","09:00","UTC",7,"2026-12-09T10:00:00Z") == at("2026-12-13T09:00:00Z"), "Sunday schedule");
        check(next("weekly","09:00","UTC",7,"2026-12-13T09:00:00Z") == at("2026-12-20T09:00:00Z"), "Weekly exact-time advances seven dates");
        check(next("daily","02:30","America/New_York",0,"2026-03-07T08:00:00Z") == at("2026-03-08T07:30:00Z"), "Spring missing 02:30 shifts to 03:30");
        check(next("daily","02:30","America/New_York",0,"2026-03-08T07:30:00Z") == at("2026-03-09T06:30:00Z"), "Day after gap restores 02:30");
        check(next("daily","01:30","America/New_York",0,"2026-11-01T04:00:00Z") == at("2026-11-01T05:30:00Z"), "Fall overlap uses first offset");
        check(next("daily","01:30","America/New_York",0,"2026-11-01T05:45:00Z") == at("2026-11-02T06:30:00Z"), "Never use second overlap occurrence");
        check(next("daily","02:15","Australia/Lord_Howe",0,"2026-10-03T16:00:00Z") == local("2026-10-05T02:15","Australia/Lord_Howe"), "Thirty-minute DST gap already passed");
        check(next("daily","02:15","Australia/Lord_Howe",0,"2026-10-03T14:00:00Z") == local("2026-10-04T02:45","Australia/Lord_Howe"), "Thirty-minute gap shifts by thirty minutes");
        check(next("weekly","09:00","Europe/Berlin",1,"2026-03-23T09:00:00Z") == at("2026-03-30T07:00:00Z"), "Weekly local time survives DST transition");
        check(next("daily","09:00","UTC",0,"2028-02-28T10:00:00Z") == at("2028-02-29T09:00:00Z"), "Leap day");
        check(next("daily","09:00","UTC",0,"2026-12-31T10:00:00Z") == at("2027-01-01T09:00:00Z"), "Year boundary");
        String[] badTimes = {"9:00","24:00","12:60","12:00:00","noon",""," 09:00"};
        for (String time : badTimes) rejects(() -> LocalAgentReminderPlan.validate("daily",time,"UTC",0));
        for (String repeat : new String[]{"once","hourly","* * * * *","","DAILY"}) rejects(() -> LocalAgentReminderPlan.validate(repeat,"09:00","UTC",0));
        rejects(() -> LocalAgentReminderPlan.validate("weekly","09:00","UTC",0));
        rejects(() -> LocalAgentReminderPlan.validate("weekly","09:00","UTC",8));
        rejects(() -> LocalAgentReminderPlan.validate("daily","09:00","UTC",1));
        rejects(() -> LocalAgentReminderPlan.validate("daily","09:00","not/a-zone",0));
        rejects(() -> LocalAgentReminderPlan.title("  "));
        rejects(() -> LocalAgentReminderPlan.title(String.join("",Collections.nCopies(201,"x"))));

        Path folder = Files.createTempDirectory("ai-anywhere-recurring-fixtures-");
        try {
            DiskStore disk = new DiskStore(folder.resolve("prefs.json"));
            long now = at("2026-12-09T00:00:00Z"), onceAt = now + 60_000;
            Map<String,String> old = new LinkedHashMap<>();
            old.put("old-once",onceAt+"\n旧版提醒\n保留第二行");
            old.put("old-overdue",(now-60_000)+"\n旧版已到期");
            disk.write(old,Collections.emptySet());
            LocalAgentReminderLedger ledger = new LocalAgentReminderLedger(disk);
            check(ledger.list().size()==2,"0.8.20 imports all existing reminders");
            check(ledger.get("old-once").at==onceAt && ledger.get("old-once").title.equals("旧版提醒\n保留第二行"),"Migration preserves IDs, instant and multiline title");
            check(ledger.get("old-once").repeat.equals("once") && new JSONObject((String)disk.all().get("old-once")).getInt("version")==2,"Migration remains once, persisted v2");
            int writes = disk.writes; ledger.list(); check(disk.writes==writes,"No repeated migration writes");
            LocalAgentReminderLedger restart = new LocalAgentReminderLedger(new DiskStore(disk.path));
            check(restart.get("old-once").at==onceAt,"Process/upgrade restart retains original due time");
            check(restart.claim("old-once",now)==null,"Early or stale pre-edit alarm cannot notify");
            check(restart.claim("old-overdue",now)!=null,"Old overdue occurrence catches up once");
            check(new LocalAgentReminderLedger(new DiskStore(disk.path)).claim("old-overdue",now)==null,"Duplicate/restart never reclaims old once");
            check(restart.claim("old-once",onceAt)!=null && restart.claim("old-once",onceAt)==null,"Same once alarm repeated only claims once");
            LocalAgentReminderPlan recurring = LocalAgentReminderPlan.recurring("daily-fixture","每日测试","daily","09:00","Asia/Shanghai",0,now);
            ledger.save(recurring,false,now);
            check(LocalAgentReminderPlan.decode(recurring.id,recurring.encode()).when().equals(recurring.when()),"Rule and explicit zone survive serialization");
            check(ledger.claim(recurring.id,recurring.at-1)==null,"Do not consume future recurrence");
            check(ledger.claim(recurring.id,recurring.at)!=null,"Due recurrence claimed");
            check(ledger.get(recurring.id).at==at("2026-12-10T01:00:00Z"),"Claim commits next occurrence before caller can notify");
            check(new LocalAgentReminderLedger(new DiskStore(disk.path)).claim(recurring.id,recurring.at)==null,"Crash after commit cannot replay occurrence");
            long longAfter=at("2027-02-01T04:00:00Z");
            check(ledger.claim(recurring.id,longAfter)!=null,"Long offline period catches up once");
            check(ledger.get(recurring.id).at==at("2027-02-02T01:00:00Z") && ledger.claim(recurring.id,longAfter)==null,"Missed dates skipped, next is strictly future");
            check(ledger.claim(recurring.id,now)==null,"Clock moving backward does not redeliver prior occurrence");
            LocalAgentReminderPlan current=ledger.get(recurring.id);
            LocalAgentReminderPlan edited=LocalAgentReminderPlan.recurring(current.id,"调整后","weekly","08:30","Europe/Berlin",1,now);
            ledger.replace(edited,current,now);
            check(ledger.get(current.id).title.equals("调整后") && ledger.get(current.id).repeat.equals("weekly"),"Edit same ID changes title, recurrence, clock and zone");
            rejects(() -> ledger.replace(current,current,now));
            check(ledger.get(current.id).encode().equals(edited.encode()),"Stale confirmation cannot overwrite a newer plan");
            check(ledger.remove(current.id) && !ledger.remove(current.id),"Cancel repeat is persistent and idempotent");
            check(ledger.claim(current.id,Long.MAX_VALUE)==null,"Already queued cancelled alarm cannot notify");
            rejects(() -> ledger.replace(edited,edited,now));
            check(ledger.get(current.id)==null,"Edit after cancellation cannot resurrect ID");
            ledger.save(recurring,false,now); disk.fail=true;
            rejects(() -> ledger.claim(recurring.id,recurring.at));
            check(new LocalAgentReminderLedger(new DiskStore(disk.path)).get(recurring.id).at==recurring.at,"Failed persistence produces no claim and preserves occurrence");
            disk.fail=false;
            rejects(() -> ledger.save(LocalAgentReminderPlan.once("past","过去",now),false,now));
            rejects(() -> ledger.save(recurring,false,now));
            Map<String,String> corrupt=new LinkedHashMap<>(); corrupt.put("unsupported","{\"version\":3}");
            disk.write(corrupt,Collections.emptySet()); byte[] before=Files.readAllBytes(disk.path);
            rejects(ledger::list);
            check(java.util.Arrays.equals(before,Files.readAllBytes(disk.path)),"Unknown future version never erased or overwritten");
            disk.write(Collections.emptyMap(),Collections.singleton("unsupported"));
            Map<String,String> capacity=new LinkedHashMap<>();
            for(int i=0;i<99;i++) capacity.put("capacity-"+i,LocalAgentReminderPlan.once("capacity-"+i,"测试",now+120_000).encode());
            disk.write(capacity,Collections.emptySet());
            check(ledger.list().size()==100,"Legacy and new entries share capacity");
            rejects(() -> ledger.save(LocalAgentReminderPlan.once("overflow","超量",now+60_000),false,now));
            LocalAgentReminderPlan replacement=LocalAgentReminderPlan.once(recurring.id,"调整不占新条目",now+180_000);
            ledger.replace(replacement,ledger.get(recurring.id),now);
            check(ledger.list().size()==100 && ledger.get(recurring.id).repeat.equals("once"),"At capacity edit can convert repeating into once");
        } finally {
            Files.deleteIfExists(folder.resolve("prefs.tmp")); Files.deleteIfExists(folder.resolve("prefs.json")); Files.deleteIfExists(folder);
        }
        JSONArray definitions=LocalAgentReminderActions.definitions();
        check(definitions.length()==2,"Only two additive structured tools");
        for(int i=0;i<definitions.length();i++) {
            JSONObject params=definitions.getJSONObject(i).getJSONObject("function").getJSONObject("parameters");
            check(!params.getBoolean("additionalProperties"),"Unknown tool keys disallowed by schema");
            check(params.getJSONArray("required").length()==params.getJSONObject("properties").length(),"All tool fields required");
        }
        JSONObject argsFixture=new JSONObject().put("title","工具测试").put("repeat","daily").put("time","09:00").put("zone","Asia/Shanghai").put("weekday","");
        LocalAgentReminderActions.Action action=LocalAgentReminderActions.prepare(null,"schedule_recurring_reminder",argsFixture);
        check(action.detail.contains("Asia/Shanghai") && action.detail.contains("每天 09:00"),"Confirmation displays actual saved zone/clock/rule");
        rejects(() -> LocalAgentReminderActions.prepare(null,"raw_shell",argsFixture));
        JSONObject extra=new JSONObject(argsFixture.toString()).put("command","arbitrary");
        rejects(() -> LocalAgentReminderActions.prepare(null,"schedule_recurring_reminder",extra));
        JSONObject wrongDay=new JSONObject(argsFixture.toString()).put("weekday",1);
        rejects(() -> LocalAgentReminderActions.prepare(null,"schedule_recurring_reminder",wrongDay));
        JSONObject missing=new JSONObject(argsFixture.toString()); missing.remove("zone");
        rejects(() -> LocalAgentReminderActions.prepare(null,"schedule_recurring_reminder",missing));
        System.out.println("LocalAgentRecurringReminderTest: "+checks+" checks passed");
    }
    private static final class DiskStore implements LocalAgentReminderLedger.Store {
        final Path path; boolean fail; int writes;
        DiskStore(Path path) { this.path=path; }
        public Map<String,?> all() {
            try {
                Map<String,Object> values=new LinkedHashMap<>();
                if(!Files.exists(path)) return values;
                JSONObject json=new JSONObject(new String(Files.readAllBytes(path),StandardCharsets.UTF_8));
                for(java.util.Iterator<String> keys=json.keys();keys.hasNext();) {String key=keys.next();values.put(key,json.get(key));}
                return values;
            } catch(Exception error) {throw new IllegalStateException(error);}
        }
        public boolean write(Map<String,String> values,Set<String> remove) {
            if(fail)return false;
            try {
                Map<String,Object> all=new LinkedHashMap<>(all()); for(String key:remove)all.remove(key);all.putAll(values);
                JSONObject json=new JSONObject();for(Map.Entry<String,Object> entry:all.entrySet())json.put(entry.getKey(),entry.getValue());
                Path tmp=path.resolveSibling("prefs.tmp");Files.write(tmp,json.toString().getBytes(StandardCharsets.UTF_8));
                Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);writes++;return true;
            } catch(Exception error){throw new IllegalStateException(error);}
        }
    }
}
