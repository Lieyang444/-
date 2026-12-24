package com.myfirstproject.backend.qa;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 评测 4.1「A-格式」规则判器（人工+规则双判中的规则半边，纯函数直测 FormatJudgeTest）。
 * 三段式=定性→依据→分步，与 Prompt 模板段序（AskService contextOf 依据段+[n] 编号）对齐：
 * ①定性：开头 200 字符内含明确定性词（肯定/否定/可行性断言，英文应答口径）；
 * ②依据：引用锚 [n] 或出处短语（according to/based on/the guide/official）；
 * ③分步：≥2 个编号步骤行 或 ≥2 个顺序连接词（first/then/next/finally/step）。
 * 启发式只判"结构在场"，语义真伪归人工判与真实供应商轨（spec：达标率≥90% 双判口径）。
 */
final class FormatJudge {

    record Verdict(boolean qualification, boolean grounding, boolean steps) {
        boolean pass() {
            return qualification && grounding && steps;
        }

        /** 报告用短码：如 QG- = 有定性有依据缺分步。 */
        String mark() {
            return (qualification ? "Q" : "-") + (grounding ? "G" : "-") + (steps ? "S" : "-");
        }
    }

    private static final List<String> QUALIFIERS = List.of(
            "yes", "no,", "not ", "you can", "cannot", "can't", "you should", "you need to",
            "it is", "it's", "there is", "there are", "the answer");
    private static final Pattern GROUNDING = Pattern.compile("\\[\\d{1,3}]|according to|based on|the guide|official");
    private static final Pattern NUMBERED = Pattern.compile("(?m)^\\s*\\d+[.)]\\s+");
    private static final List<String> SEQUENCE = List.of("first", "then", "next", "finally", "step ");

    static Verdict judge(String answer) {
        if (answer == null || answer.isBlank()) {
            return new Verdict(false, false, false);
        }
        String lower = answer.toLowerCase(Locale.ROOT);
        String head = lower.substring(0, Math.min(200, lower.length()));
        boolean qualification = QUALIFIERS.stream().anyMatch(head::contains);
        boolean grounding = GROUNDING.matcher(lower).find();
        int numbered = 0;
        Matcher m = NUMBERED.matcher(lower);
        while (m.find()) {
            numbered++;
        }
        boolean steps = numbered >= 2 || SEQUENCE.stream().filter(lower::contains).count() >= 2;
        return new Verdict(qualification, grounding, steps);
    }

    private FormatJudge() {
    }
}
