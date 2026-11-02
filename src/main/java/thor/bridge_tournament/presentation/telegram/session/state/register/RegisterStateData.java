package thor.bridge_tournament.presentation.telegram.session.state.register;

import lombok.Data;

@Data
public class RegisterStateData {
    private final boolean partner;

    public RegisterStateData() {
        this(false);
    }

    public RegisterStateData(boolean partner) {
        this.partner = partner;
    }

    private String name;

    private String surname;

    private Double sportCategory;
}
