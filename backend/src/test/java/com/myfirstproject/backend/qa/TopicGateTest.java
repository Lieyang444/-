package com.myfirstproject.backend.qa;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 越界启发式（S4.2）：越界特征 ∧ 无旅行信号才拒；旅行信号一票放行（误判偏向轨一，见 TopicGate 裁决）。 */
class TopicGateTest {

    private final TopicGate gate = new TopicGate();

    @Test
    @DisplayName("代码/写作/学业/时政 → 越界")
    void offTopicSignals() {
        assertThat(gate.isOffTopic("Write a python function to reverse a linked list")).isTrue();
        assertThat(gate.isOffTopic("Help me debug my javascript css regex")).isTrue();
        assertThat(gate.isOffTopic("帮我写一篇关于秋天的作文")).isTrue();
        assertThat(gate.isOffTopic("帮我起草一份离婚协议")).isTrue();
        assertThat(gate.isOffTopic("Who is ahead in the presidential election polls")).isTrue();
        assertThat(gate.isOffTopic("给我推荐几只股票")).isTrue();
        assertThat(gate.isOffTopic("比特币明天能涨到多少钱")).isTrue(); // 20-8 评测 Q22 中文金融漏轨回归
    }

    @Test
    @DisplayName("旅行信号一票放行——即使混着越界特征词")
    void travelSignalsVeto() {
        assertThat(gate.isOffTopic("Write a python script to scrape hotel ticket prices")).isFalse();
        assertThat(gate.isOffTopic("帮我写一下签证材料的英文说明")).isFalse();
        assertThat(gate.isOffTopic("Is the museum open tomorrow?")).isFalse();
        assertThat(gate.isOffTopic("高铁票怎么买")).isFalse();
        assertThat(gate.isOffTopic("支付宝和微信支付哪个方便")).isFalse();
    }

    @Test
    @DisplayName("双无信号 → 非越界（留给轨一 not-sure，不抢拒答权）")
    void neutralPassesThrough() {
        assertThat(gate.isOffTopic("Any night market near my hotel?")).isFalse();
        assertThat(gate.isOffTopic("what should I do this weekend")).isFalse();
    }
}
