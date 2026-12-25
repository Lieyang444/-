package com.myfirstproject.backend.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 默认通道：本机没有 SMTP，验证链接只能落在应用日志里，由人工复制完成验证（R12 明文要求的实现）。
 * 一旦配置了 {@code spring.mail.host}，{@link MailConfig} 就换走 SMTP 通道，本类不再被选中。
 *
 * <p>日志行受 R8 白名单约束：只出现收件人与一次性链接，不出现口令字段、密码哈希或 token 摘要
 * （{@code MailSenderTest} 逐条锁）。链接进日志是本地通道的既定语义——它 30 分钟过期、一次性消费，
 * 且与响应体无关（R12：链接 MUST NOT 出现在响应里）。
 */
final class LogMailSender implements MailSender {

    private static final Logger LOG = LoggerFactory.getLogger(LogMailSender.class);

    @Override
    public void send(VerificationMail mail) {
        LOG.info("[dev mail channel] to={} subject={} body={}", mail.to(), mail.subject(), mail.body());
    }
}
