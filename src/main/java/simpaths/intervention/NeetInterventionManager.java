package simpaths.intervention;

import microsim.data.ExportCSV;
import microsim.engine.AbstractSimulationManager;
import microsim.event.Event;
import microsim.event.EventGroup;
import microsim.event.EventListener;
import microsim.event.SingleTargetEvent;
import simpaths.data.Parameters;
import simpaths.model.BenefitUnit;
import simpaths.model.Person;
import simpaths.model.SimPathsModel;
import simpaths.model.enums.Les_c4;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * NEET return-to-work programme (main and ancillary modules) and its mental-health MCS shock, run as an extra
 * JAS-mine simulation manager next to SimPathsModel. It inserts four events into the model's schedule.
 */
public class NeetInterventionManager extends AbstractSimulationManager implements EventListener {

    static final int PROGRAMME_YEARS = 5;
    static final int MIN_AGE = 18;
    static final int MAX_AGE = 24;
    static final String CSV_FILE = "NeetInterventionParticipants.csv";

    enum Module { MAIN, ANCILLARY }

    enum Processes { SELECT, AFTER_LABOUR_MARKET, MCS_SHOCK, RECORD_HISTORY }

    /** A person's state at the end of one simulated year. */
    record YearState(int year, boolean onBenefits, Les_c4 status, boolean atRisk) {
        boolean unemployed() { return atRisk && status == Les_c4.NotEmployed; }
        boolean employed() { return status == Les_c4.EmployedOrSelfEmployed; }
    }

    private record History(YearState last, YearState prev) {}

    private record Participant(Person person, Module module) {}

    private final SimPathsModel model;
    private final NeetLauncher.Config cfg;
    private Map<Long, History> history = new HashMap<>();
    private final Set<Long> everSelected = new HashSet<>();
    private final List<Participant> participants = new ArrayList<>();   // this year's entrants

    NeetInterventionManager(SimPathsModel model, NeetLauncher.Config cfg) {
        this.model = model;
        this.cfg = cfg;
    }

    /**
     * Module a person qualifies for in {@code year}, or null. {@code last} and {@code prev} are the person's states
     * at the end of years t-1 and t-2.
     * "On benefits" means the benefit unit receives UC or a legacy (non-UC) benefit.
     * MAIN: on benefits and unemployed in both t-2 and t-1. ANCILLARY: employed in t-2, on benefits and unemployed
     * in t-1 (benefits in t-2 are not checked).
     */
    static Module classify(int year, int age, boolean atRiskNow, YearState last, YearState prev) {
        if (age < MIN_AGE || age > MAX_AGE || !atRiskNow || last == null || prev == null) return null;
        if (last.year() != year - 1 || prev.year() != year - 2) return null;
        if (!last.onBenefits() || !last.unemployed()) return null;
        if (prev.onBenefits() && prev.unemployed()) return Module.MAIN;
        return prev.employed() ? Module.ANCILLARY : null;
    }

    @Override
    public void buildObjects() {
        int first = cfg.startYear();
        int last = first + PROGRAMME_YEARS - 1;
        if (cfg.returnToWork() && Parameters.enableIntertemporalOptimisations)
            throw new IllegalStateException("NEET return-to-work needs enableIntertemporalOptimisations: false");
        if (first < model.getStartYear() + 2)
            throw new IllegalStateException("neetStartYear must be at least startYear + 2 = " + (model.getStartYear() + 2)
                    + ", because eligibility looks back two years");
        if (model.isLabourMarketCovid19On() && first <= 2021 && last >= 2020)
            throw new IllegalStateException("NEET programme years overlap the Covid-19 labour market module (2020-2021)");
        if (model.isAlignEmployment() && first <= Parameters.EMPLOYMENT_ALIGNMENT_END_YEAR)
            System.out.println("WARNING: NEET programme overlaps employment alignment, which may offset it");
        if (first > model.getEndYear())
            System.out.println("WARNING: neetStartYear is after endYear, so the NEET programme never runs");
        System.out.println("NEET intervention on: " + cfg);
    }

    @Override
    public void buildSchedule() {
        EventGroup yearly = Internals.yearlySchedule(model);
        insert(yearly, SimPathsModel.Processes.LabourMarketUpdate, 0, Processes.SELECT);
        insert(yearly, SimPathsModel.Processes.LabourMarketUpdate, 1, Processes.AFTER_LABOUR_MARKET);
        insert(yearly, Person.Processes.HealthMCS2, 1, Processes.MCS_SHOCK);
        insert(yearly, SimPathsModel.Processes.EndYear, 0, Processes.RECORD_HISTORY);
        insert(Internals.firstYearSchedule(model), SimPathsModel.Processes.EndYear, 0, Processes.RECORD_HISTORY);
    }

    /** Inserts one of this manager's events just before (offset 0) or just after (offset 1) the anchor event. */
    private void insert(EventGroup group, Enum<?> anchor, int offset, Processes process) {
        List<Event> actions = group.getActions();   // the live list the engine fires each year
        for (int i = 0; i < actions.size(); i++) {
            if (Internals.eventType(actions.get(i)) == anchor) {
                actions.add(i + offset, new SingleTargetEvent(this, process));
                return;
            }
        }
        throw new IllegalStateException("NEET intervention: event " + anchor + " not found in the SimPaths schedule");
    }

    @Override
    public void onEvent(Enum<?> type) {
        switch ((Processes) type) {
            case SELECT -> select();
            case AFTER_LABOUR_MARKET -> afterLabourMarket();
            case MCS_SHOCK -> mcsShock();
            case RECORD_HISTORY -> recordHistory();
        }
    }

    // Runs after Aging, schooling and retirement, so age and at-risk status are this year's.
    private void select() {
        participants.clear();
        int year = model.getYear();
        if (year < cfg.startYear() || year >= cfg.startYear() + PROGRAMME_YEARS) return;
        for (Person person : model.getPersons()) {
            int age = person.getDemAge();
            if (age < MIN_AGE || age > MAX_AGE || everSelected.contains(person.getId())) continue;
            History h = history.get(person.getId());
            if (h == null) continue;
            Module module = classify(year, age, person.atRiskOfWork(), h.last(), h.prev());
            if (module != null) {
                participants.add(new Participant(person, module));
                everSelected.add(person.getId());
            }
        }
        if (cfg.returnToWork() && !participants.isEmpty())
            FullTimeGate.install(participants.stream().map(p -> p.person().getId()).collect(Collectors.toSet()));
        long main = participants.stream().filter(p -> p.module() == Module.MAIN).count();
        System.out.println("NEET programme " + year + ": " + main + " main and " + (participants.size() - main)
                + " ancillary participants");
    }

    private void afterLabourMarket() {
        FullTimeGate.uninstall();
        if (participants.isEmpty()) return;
        if (cfg.returnToWork()) {
            long notFullTime = participants.stream().filter(
                    p -> p.person().getLabourSupplyWeekly().getRepresentativeHours() < FullTimeGate.MIN_HOURS).count();
            if (notFullTime > 0)
                System.out.println("WARNING: " + notFullTime + " NEET participants are not in a 30h+ band after the labour market");
        }
        writeParticipants();
    }

    private void mcsShock() {
        if (!cfg.mcsShock()) return;
        for (Participant participant : participants) {
            Person person = participant.person();
            double mcs = person.getHealthMentalMcs();   // -1 means missing
            if (mcs >= 0.) person.setHealthMentalMcs(Math.max(0., Math.min(100., mcs + cfg.mcsShockSize())));
        }
    }

    private void recordHistory() {
        int year = model.getYear();
        boolean startYear = year == model.getStartYear();
        Map<Long, History> next = new HashMap<>();   // rebuilt each year, so people who left the population drop out
        for (Person person : model.getPersons()) {
            if (person.getDemAge() > MAX_AGE) continue;
            // No tax-benefit match runs in the start year, so it uses the person-level UC / non-UC flags from input
            // data; later years use the benefit unit's UC / legacy flags from that year's tax-benefit match.
            BenefitUnit unit = person.getBenefitUnit();
            boolean onBenefits = startYear
                    ? person.isReceivesBenefitsFlagUC() || person.isReceivesBenefitsFlagNonUC()
                    : unit.getReceivedUC() == 1 || unit.getReceivedLegacyBenefits() == 1;
            History old = history.get(person.getId());
            YearState state = new YearState(year, onBenefits, person.getLabC4(), person.atRiskOfWork());
            next.put(person.getId(), new History(state, old == null ? null : old.last()));
        }
        history = next;
    }

    private void writeParticipants() {
        Path dir = Path.of(ExportCSV.directory);
        Path file = dir.resolve(CSV_FILE);
        double shock = cfg.mcsShock() ? cfg.mcsShockSize() : 0.;
        try {
            Files.createDirectories(dir);
            boolean newFile = Files.notExists(file);
            try (BufferedWriter out = Files.newBufferedWriter(file, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                if (newFile) out.write("year,personId,module,age,gender,labourBand,labC4,mcsShock\n");
                for (Participant participant : participants) {
                    Person p = participant.person();
                    out.write(model.getYear() + "," + p.getId() + "," + participant.module() + "," + p.getDemAge() + ","
                            + p.getDemMaleFlag() + "," + p.getLabourSupplyWeekly() + "," + p.getLabC4() + "," + shock + "\n");
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
