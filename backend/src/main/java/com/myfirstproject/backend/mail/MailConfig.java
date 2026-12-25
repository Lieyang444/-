package com.myfirstproject.backend.mail;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * 发信通道选择（R12）："配了 SMTP 就真发，没配就写日志"。
 *
 * <p>判据用 {@code JavaMailSender} 这个 bean 在不在，而不是在自己的 {@code @Configuration} 上写
 * {@code @ConditionalOnProperty(spring.mail.host)}：后者要和本库自动配置的装配顺序较劲（用户配置
 * 默认先于自动配置求值，条件与 bean 的实际存在与否并不保证同步），而 Boot 的
 * {@code MailSenderAutoConfiguration} 本身就是"有 spring.mail.host 才造 bean"——直接问 bean
 * 在不在，判据与它同源，两个通道也必然恰好一个被选中（{@code MailSenderTest} 锁默认侧）。
 */
@Configuration(proxyBeanMethods = false)
public class MailConfig {

    @Bean
    MailSender mailSender(ObjectProvider<JavaMailSender> javaMailSenders,
                          @Value("${spring.mail.username:noreply@localhost}") String from) {
        JavaMailSender smtp = javaMailSenders.getIfAvailable();
        return smtp == null ? new LogMailSender() : new SmtpMailSender(smtp, from);
    }
}
