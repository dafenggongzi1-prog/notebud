import com.sophia.noteassistant.Router;
import java.util.List;
public class RouterTest {
    static int pass=0, fail=0;
    static void ok(String name, boolean cond, String detail){
        System.out.println((cond?"PASS":"FAIL")+" "+name+" "+detail);
        if(cond)pass++;else fail++;
    }
    static void check(String input, String expect) {
        Router.Result r = Router.classify(input, Router.isEnglish(input) ? "en" : "zh");
        ok("["+input+"]", r.type.equals(expect), "-> "+r.type+" expect "+expect+" conf="+r.confidence+" due="+(r.dueAt>0)+" reason="+r.reason);
    }
    public static void main(String[] a) {
        // original 8
        check("提醒我明天下午3点给张总打电话", "reminder");
        check("别忘了后天上午9点交房租", "reminder");
        check("研究一下固态电池的最新进展", "research");
        check("我记过什么关于喝水量的笔记", "query");
        check("查我的笔记里关于丹麦签证的内容", "query");
        check("这周要完成季度报告提交", "task");
        check("今天想到一个想法，笔记助理可以自动归类", "note");
        check("30分钟后提醒我喝水", "reminder");
        // acceptance: obvious 5
        check("记一下，丹麦集体协议薪门槛是32.2万克朗", "note");
        check("明天下午3点提醒我给张总打电话", "reminder");
        check("这周把季度报告交了", "task");
        check("研究一下固态电池最新进展", "research");
        check("我之前记过什么关于喝水量的", "query");
        // compound splits
        List<Router.Result> c1 = Router.classifyAll("研究一下丹麦签证，周五提醒我看结果");
        ok("compound1", c1.size()==2 && c1.get(0).type.equals("research") && c1.get(1).type.equals("reminder") && c1.get(1).dueAt>0, "n="+c1.size()+" "+types(c1));
        List<Router.Result> c2 = Router.classifyAll("记一下今晚非农21:30，出来了提醒我看BTC");
        ok("compound2", c2.size()==2 && c2.get(0).type.equals("note") && c2.get(1).type.equals("reminder"), "n="+c2.size()+" "+types(c2));
        List<Router.Result> c3 = Router.classifyAll("明天要交报告，今晚9点提醒我检查一遍");
        ok("compound3", c3.size()==2 && c3.get(0).type.equals("task") && c3.get(1).type.equals("reminder") && c3.get(1).dueAt>0, "n="+c3.size()+" "+types(c3));
        // negation: 0 false creates
        Router.Result n1 = Router.classify("不用提醒我喝水了");
        ok("negation-cancel", n1.action.equals("cancel_reminder"), "action="+n1.action+" title="+n1.title);
        Router.Result n2 = Router.classify("刚才那条笔记删掉");
        ok("negation-delete", n2.action.equals("delete_last"), "action="+n2.action);
        check("不是任务，就是随口记一下", "note");
        // relative / vague
        Router.Result v1 = Router.classify("下周一上午提醒我开会");
        ok("next-monday", v1.type.equals("reminder") && v1.dueAt>System.currentTimeMillis(), "due="+new java.util.Date(v1.dueAt));
        Router.Result v2 = Router.classify("半小时后叫我");
        ok("half-hour", v2.type.equals("reminder") && Math.abs(v2.dueAt-System.currentTimeMillis()-1800000L)<60000, "dueInMin="+((v2.dueAt-System.currentTimeMillis())/60000));
        Router.Result v3 = Router.classify("回头有空研究一下本地模型机");
        ok("vague-research-ask", v3.confidence<0.75 && v3.dueAt==0, "type="+v3.type+" conf="+v3.confidence);
        Router.Result v4 = Router.classify("嗯那个，就是上次说的那个事");
        ok("vague-ask", v4.confidence<0.75, "type="+v4.type+" conf="+v4.confidence);
        long t = Router.parseTime("明天下午3点半", System.currentTimeMillis());
        System.out.println("parse 明天下午3点半 -> " + new java.util.Date(t));
        ok("parse-time", t>System.currentTimeMillis(), "");
        // English suite (v6 bilingual)
        check("Note that the Denmark salary threshold is 322k kroner", "note");
        check("Remind me tomorrow at 3pm to call the client", "reminder");
        check("Submit the quarterly report this week", "task");
        check("Research the latest solid-state battery progress", "research");
        check("What did I note about water intake?", "query");
        check("Don't forget to pay rent tomorrow at 9am", "reminder");
        check("I need to buy groceries", "task");
        Router.Result en1 = Router.classify("Don't remind me about water", "en");
        ok("en-negation", en1.action.equals("cancel_reminder"), "action="+en1.action);
        Router.Result en2 = Router.classify("Remind me next Monday at 9am about the meeting", "en");
        ok("en-next-monday", en2.type.equals("reminder") && en2.dueAt>System.currentTimeMillis(), "due="+new java.util.Date(en2.dueAt));
        Router.Result en3 = Router.classify("Remind me in 30 minutes to drink water", "en");
        ok("en-in-30min", en3.type.equals("reminder") && Math.abs(en3.dueAt-System.currentTimeMillis()-1800000L)<60000, "dueInMin="+((en3.dueAt-System.currentTimeMillis())/60000));
        List<Router.Result> ec = Router.classifyAll("Research the Denmark visa, remind me on Friday to check the result", "en");
        ok("en-compound", ec.size()==2 && ec.get(0).type.equals("research") && ec.get(1).type.equals("reminder"), "n="+ec.size()+" "+types(ec));
        long et = Router.parseTimeEn("tomorrow at 3:30pm", System.currentTimeMillis());
        ok("en-parse-time", et>System.currentTimeMillis(), new java.util.Date(et).toString());
        System.out.println(pass+" passed, "+fail+" failed");
        if (fail>0) System.exit(1);
    }
    static String types(List<Router.Result> l){ StringBuilder sb=new StringBuilder(); for(Router.Result r:l)sb.append(r.type).append("/"); return sb.toString(); }
}
