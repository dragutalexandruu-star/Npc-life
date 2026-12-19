package invariants;

/** Entry point: esegue tutte le suite di invarianti, exit 0/1. */
public final class InvariantMain {
    public static void main(String[] args) {
        MoneyInvariants.run();
        SalaryInvariants.run();
        MembershipInvariants.run();
        FamilyInvariants.run();
        SerializationInvariants.run();
        System.exit(Harness.summary());
    }
}
