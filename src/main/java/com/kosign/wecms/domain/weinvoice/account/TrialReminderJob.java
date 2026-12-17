package com.kosign.wecms.domain.weinvoice.account;

import com.kosign.wecms.common.lock.JobLockNames;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplates;
import com.kosign.wecms.domain.weinvoice.account.mail.WeInvoiceMailer;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * C8 of UI Spec v1.4 §3.24: once a day, e-mail the owners whose 14-day trial ends in {@value #DAYS_BEFORE} days.
 * Sent at most once per account (checked in {@code winv_mail_send_log}). Does nothing while WeInvoice or its SMTP
 * settings are not configured, so no environment variable is needed to keep it off.
 */
@Slf4j
@Component
public class TrialReminderJob {

    static final int DAYS_BEFORE = 3;
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private final WeInvoiceDb db;
    private final WeInvoiceAccountRepository accounts;
    private final WeInvoiceMailer mailer;
    private final WeInvoiceAccountService accountService;

    public TrialReminderJob(WeInvoiceDb db, WeInvoiceAccountRepository accounts, WeInvoiceMailer mailer,
                            WeInvoiceAccountService accountService) {
        this.db = db;
        this.accounts = accounts;
        this.mailer = mailer;
        this.accountService = accountService;
    }

    @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Ho_Chi_Minh")
    @SchedulerLock(name = JobLockNames.WEINVOICE_TRIAL_REMINDER, lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void run() {
        if (!db.enabled() || !mailer.configured()) return;
        try {
            int sent = remind(LocalDate.now(VN));
            if (sent > 0) log.info("WeInvoice trial reminders sent: {}", sent);
        } catch (DataAccessException e) {
            log.warn("WeInvoice trial reminder skipped: {}", e.getMostSpecificCause().getMessage());
        }
    }

    /** Returns the number of e-mails sent. */
    int remind(LocalDate today) {
        LocalDate end = today.plusDays(DAYS_BEFORE);
        int sent = 0;
        for (WeInvoiceAccount a : accounts.trialEndingOn(end.format(DateTimeFormatter.BASIC_ISO_DATE))) {
            if (mailer.alreadySent(MailTemplates.TRIAL, a.userId())) continue;
            if (mailer.send(a.eml(), a.userId(),
                    MailTemplates.trialEnding(accountService.base(), a.userNm(), a.userId(), end, DAYS_BEFORE)).sent()) {
                sent++;
            }
        }
        return sent;
    }
}
