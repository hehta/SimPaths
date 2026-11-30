package simpaths.intervention;

import microsim.statistics.IDoubleSource;
import microsim.statistics.regression.LinearRegression;
import simpaths.model.BenefitUnit;
import simpaths.model.Person;
import simpaths.model.enums.Labour;

import java.util.Set;

/**
 * Labour-supply utility regression that rules out jobs under 30 hours a week for NEET programme participants.
 *
 * <p>While installed (for one LabourMarketUpdate), every labour option that puts a participant in the ZERO, TEN or
 * TWENTY band scores BLOCKED, so its choice probability is exactly zero. The model's own draw then picks among the
 * THIRTY, THIRTY_EIGHT, FORTY_FIVE and FIFTY_FIVE bands with its usual relative probabilities, using the same random
 * draw, and computes taxes, benefits, UC receipt and earnings for that choice as for anyone else.</p>
 */
final class FullTimeGate extends LinearRegression {

    static final int MIN_HOURS = Labour.THIRTY.getRepresentativeHours();
    private static final double BLOCKED = -1.0e6;   // exp(BLOCKED - max score) underflows to exactly 0

    private final LinearRegression original;
    private final Set<Long> participants;

    private FullTimeGate(LinearRegression original, Set<Long> participants) {
        super(Internals.coefficientMap(original));   // same map, so getCoefficient and alignment edits are unchanged
        this.original = original;
        this.participants = participants;
    }

    @Override
    public <T extends Enum<T>> double getScore(IDoubleSource source, Class<T> type) {
        if (source instanceof BenefitUnit unit && (belowFullTime(unit.getMale()) || belowFullTime(unit.getFemale())))
            return BLOCKED;
        return super.getScore(source, type);
    }

    // Uses the band being scored, not realised hours: a THIRTY band can realise as 26 hours.
    private boolean belowFullTime(Person person) {
        return person != null && participants.contains(person.getId())
                && person.getLabourSupplyWeekly().getRepresentativeHours() < MIN_HOURS;
    }

    /** Replaces every labour-supply utility regression in Parameters with a gate over these participants. */
    static void install(Set<Long> participantIds) {
        Set<Long> ids = Set.copyOf(participantIds);   // immutable: read concurrently by the parallel labour market
        for (int i = 0; i < Internals.LABOUR_SUPPLY_UTILITY_FIELDS.length; i++) {
            LinearRegression current = Internals.labourSupplyUtility(i);
            if (current instanceof FullTimeGate gate) current = gate.original;
            Internals.setLabourSupplyUtility(i, new FullTimeGate(current, ids));
        }
    }

    /** Puts the original regressions back. Does nothing when no gate is installed. */
    static void uninstall() {
        for (int i = 0; i < Internals.LABOUR_SUPPLY_UTILITY_FIELDS.length; i++) {
            if (Internals.labourSupplyUtility(i) instanceof FullTimeGate gate)
                Internals.setLabourSupplyUtility(i, gate.original);
        }
    }
}
