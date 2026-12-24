package com.myfirstproject.backend.qa;

import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 评测判据器自测（CI，纯函数）：三段式三信号在场/缺失矩阵 + 桩 FORMAT 应答必过（判据链路自锁）。 */
class FormatJudgeTest {

    private static final String FORMAT_ANSWER = AiStubServer.FORMAT_CHUNKS.stream()
            .collect(Collectors.joining());

    @Test
    void formatStubAnswerPasses() {
        assertThat(FormatJudge.judge(FORMAT_ANSWER).pass()).isTrue();
    }

    @Test
    void numberedStepsOrSequenceWordsBothCount() {
        assertThat(FormatJudge.judge("Yes it works. Based on the guide [2]:\n1. a\n2. b").steps()).isTrue();
        assertThat(FormatJudge.judge(
                "Yes it works. Based on the guide, first download the app, then scan the code.").steps()).isTrue();
        assertThat(FormatJudge.judge("Yes it works. Based on the guide, just show your passport.").steps()).isFalse();
    }

    @Test
    void missingSegmentFailsAndMarkLocalizes() {
        var noGrounding = FormatJudge.judge("Yes it is open.\n1. Buy a pass.\n2. Enter early.");
        assertThat(noGrounding.pass()).isFalse();
        assertThat(noGrounding.grounding()).isFalse();
        assertThat(noGrounding.mark()).isEqualTo("Q-S");

        var noSteps = FormatJudge.judge("Yes it is open. According to the guide it opens at 9.");
        assertThat(noSteps.pass()).isFalse();
        assertThat(noSteps.steps()).isFalse();

        var noQualification = FormatJudge.judge(
                "The opening hours vary by season [1]. 1. Check the site.\n2. Book early.");
        assertThat(noQualification.qualification()).isFalse();
    }

    @Test
    void blankOrNullFails() {
        assertThat(FormatJudge.judge(null).pass()).isFalse();
        assertThat(FormatJudge.judge("   ").pass()).isFalse();
    }
}
