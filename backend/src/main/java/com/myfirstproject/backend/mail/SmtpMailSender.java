package com.myfirstproject.backend.mail;

import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * 真实发信通道：仅当配置了 {@code spring.mail.host}（Boot 才会造出 {@link JavaMailSender}）时被
 * {@link MailConfig} 选中。发信凭据全部来自 Spring Mail 的标准配置项，本项目不引入第二套凭据来源。
 *
 * <p>from 复用 {@code spring.mail.username}：SMTP 服务器一般拒绝非本人身份的发信地址，
 * 单独给一个 from 只会制造"配置对了仍被服务器拒"的隐性故障。
 */
final class SmtpMailSender implements MailSender {

    private final JavaMailSender javaMailSender;
    private final String from;

    SmtpMailSender(JavaMailSender javaMailSender, String from) {
        this.javaMailSender = javaMailSender;
        this.from = from;
    }

    @Override
    public void send(VerificationMail mail) {
        javaMailSender.send(message(mail, from));
    }

    /** 纯映射，独立出来才能不连 SMTP 服务器就验证"一封信的四个字段都落对了"。 */
    static SimpleMailMessage message(VerificationMail mail, String from) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(mail.to());
        message.setSubject(mail.subject());
        message.setText(mail.body());
        return message;
    }
}
