package com.meshledger.service;

import com.meshledger.model.Account;
import com.meshledger.model.AccountRepository;
import com.meshledger.model.JournalEntry;
import com.meshledger.model.JournalRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Do the books balance? Three checks, all of which must hold after any number
 * of payments, duplicates and crashes:
 *
 *   1. total debits = total credits across the whole journal;
 *   2. every account's balance = its credits − its debits (its opening
 *      balance is a credit too), so no balance changed without a journal line;
 *   3. the total of all balances = the total opened, so no money was made or lost.
 */
@Service
public class BooksCheck {

    @Autowired private AccountRepository accounts;
    @Autowired private JournalRepository journal;

    public record Result(BigDecimal debits, BigDecimal credits, BigDecimal totalBalances, BigDecimal totalOpened,
                         List<String> problems) {
        public boolean balanced() { return problems.isEmpty(); }
    }

    @Transactional(readOnly = true)
    public Result run() {
        List<String> problems = new ArrayList<>();
        BigDecimal debits = journal.total(JournalEntry.Direction.DEBIT);
        BigDecimal credits = journal.total(JournalEntry.Direction.CREDIT);
        if (debits.compareTo(credits) != 0) problems.add("debits " + debits + " != credits " + credits);

        BigDecimal totalBalances = BigDecimal.ZERO;
        for (Account a : accounts.findAll()) {
            totalBalances = totalBalances.add(a.getBalance());
            BigDecimal fromJournal = journal.net(a.getVpa());
            if (a.getBalance().compareTo(fromJournal) != 0) {
                problems.add(a.getVpa() + " balance " + a.getBalance() + " != journal " + fromJournal);
            }
        }
        BigDecimal totalOpened = journal.net(JournalEntry.OPENING_EQUITY).negate();
        if (totalBalances.compareTo(totalOpened) != 0) {
            problems.add("balances total " + totalBalances + " != opened " + totalOpened);
        }
        return new Result(debits, credits, totalBalances, totalOpened, problems);
    }
}
