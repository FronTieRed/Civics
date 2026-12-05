package dev.fosse.civics.core.tax;

import dev.fosse.civics.core.office.Office;

/** One set of tax rates and salaries. Amounts are whole units, percentages are basis points (500 = 5.00%). */
public record TaxRates(long flat, int wealthBp, int feeBp, long salaryLeader, long salaryJudge, long salaryPolice) {

    public long salary(Office office) {
        return switch (office) {
            case LEADER -> salaryLeader;
            case JUDGE -> salaryJudge;
            case POLICE -> salaryPolice;
        };
    }
}
