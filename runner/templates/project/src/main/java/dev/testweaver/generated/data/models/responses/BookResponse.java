package dev.testweaver.generated.data.models.responses;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BookResponse {
    private String id;
    private String isbn;
    private String vendorId;
    private String title;
    private int totalCopies;
    private int availableCopies;
}
