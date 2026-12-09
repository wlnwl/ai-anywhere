package local.ai.anywhere;

public final class CalendarFollowupTest {
    private static int checks;
    public static void main(String[] args) {
        for (String value : new String[]{"明天的会改到4点，短信告诉参会的人", "把会议推迟一小时，短信通知参会人", "日程调整后短信告知与会者"})
            require(CalendarFollowup.requested(value), "compound calendar follow-up preserved");
        for (String value : new String[]{null,"给张三发短信说我六点到","明天会议改到4点","不要短信通知参会人","会议改期，无需短信告知参会人","不用短信通知参会者"})
            require(!CalendarFollowup.requested(value), "not an implicit notification");
        require("+8613812345678".equals(CalendarFollowup.number("+86 138 1234 5678")), "phone formatted for exact single recipient");
        require("01012345678".equals(CalendarFollowup.number("(010)1234-5678")), "ordinary phone punctuation normalized");
        for (String value : new String[]{null,"","123;456","123,456","123?body=bad","123#456","12","+12","tel:123456","１２３４５６","123\n456","+123456789012345678901"})
            require(CalendarFollowup.number(value) == null, "invalid recipient cannot alter SMS intent");
        System.out.println("CalendarFollowupTest: " + checks + " checks passed; no SMS sent");
    }
    private static void require(boolean value,String label) { checks++; if(!value) throw new AssertionError(label); }
}
