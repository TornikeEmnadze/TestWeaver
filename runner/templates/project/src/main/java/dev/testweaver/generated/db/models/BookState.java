package dev.testweaver.generated.db.models;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BookState {
    private String title;
    private String vendorId;
    private int totalCopies;
    private int availableCopies;
}
