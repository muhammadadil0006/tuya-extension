package com.powerwatch.service

import com.powerwatch.BuildConfig
import java.util.Date
import java.util.Properties
import javax.mail.Authenticator
import javax.mail.Message
import javax.mail.PasswordAuthentication
import javax.mail.Session
import javax.mail.Transport
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart

/** Sends mail through the SMTP account compiled in from `.env`. Blocking: call off the main thread. */
object Mailer {
    val configured: Boolean get() = BuildConfig.SMTP_HOST.isNotBlank() && BuildConfig.SMTP_USER.isNotBlank() && BuildConfig.SMTP_PASS.isNotBlank()

    fun send(to: String, subject: String, body: String, html: String? = null) {
        check(configured) { "No mail server in this build" }
        val port = BuildConfig.SMTP_PORT.ifBlank { "465" }
        val props = Properties().apply {
            put("mail.smtp.host", BuildConfig.SMTP_HOST)
            put("mail.smtp.port", port)
            put("mail.smtp.auth", "true")
            if (port == "465") put("mail.smtp.ssl.enable", "true")
            else { put("mail.smtp.starttls.enable", "true"); put("mail.smtp.starttls.required", "true") }
            put("mail.smtp.ssl.checkserveridentity", "true")
            put("mail.smtp.connectiontimeout", "15000")
            put("mail.smtp.timeout", "20000")
            put("mail.smtp.writetimeout", "20000")
        }
        val session = Session.getInstance(props, object : Authenticator() {
            override fun getPasswordAuthentication() = PasswordAuthentication(BuildConfig.SMTP_USER, BuildConfig.SMTP_PASS)
        })
        // The library finds its multipart writer through this loader, which background threads may lack.
        Thread.currentThread().contextClassLoader = Mailer::class.java.classLoader
        Transport.send(
            MimeMessage(session).apply {
                setFrom(InternetAddress(BuildConfig.EMAIL_FROM.ifBlank { BuildConfig.SMTP_USER }))
                setRecipients(Message.RecipientType.TO, InternetAddress.parse(to, true))
                setSubject(subject, "UTF-8")
                if (html == null) setText(body, "UTF-8")
                else setContent(
                    // Mail apps show the last part they understand: HTML, with the text as fallback.
                    MimeMultipart(
                        "alternative",
                        MimeBodyPart().apply { setText(body, "UTF-8") },
                        MimeBodyPart().apply { setText(html, "UTF-8", "html") },
                    )
                )
                sentDate = Date()
            }
        )
    }
}
