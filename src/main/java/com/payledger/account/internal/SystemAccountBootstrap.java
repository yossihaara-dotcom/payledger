package com.payledger.account.internal;

import com.payledger.account.AccountFacade;
import com.payledger.account.AccountType;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class SystemAccountBootstrap implements ApplicationRunner {

    private final AccountService accountService;

    public SystemAccountBootstrap(AccountService accountService) {
        this.accountService = accountService;
    }

    @Override
    public void run(ApplicationArguments args) {
        accountService.ensureSystemAccount(
                AccountFacade.SYSTEM_EXTERNAL_SETTLEMENT_CODE,
                AccountType.EXTERNAL_SETTLEMENT
        );
        accountService.ensureSystemAccount(
                AccountFacade.SYSTEM_CLEARING_CODE,
                AccountType.SYSTEM_CLEARING
        );
        accountService.ensureSystemAccount(
                AccountFacade.SYSTEM_FEES_CODE,
                AccountType.SYSTEM_FEES
        );
    }
}
