package blueprint.workflowmodule.loanapproval.model;

import io.vanillabp.spi.service.NoSyncWithBPMS;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The workflow aggregate: one entity per workflow instance, holding everything the
 * process needs to know. There are no process variables - this is the single source of
 * truth, and it stays a normal JPA entity your application can use like any other.
 *
 * <p>
 * Nothing of this class reaches the BPMS. It is annotated {@code @NoSyncWithBPMS}, and no
 * attribute takes that back: the model has one service task and no expression reading the
 * aggregate, so the BPMS needs none of this data. The day an expression in the model reads
 * an attribute, that attribute gets {@code @SyncWithBPMS} and the rest stays where it is.
 * </p>
 *
 * <p>
 * The loan request id travels anyway. A BPMS without a business key of its own is given the
 * aggregate's ID, because that is how VanillaBP finds the workflow again.
 * </p>
 *
 * @see <a href=
 *      "https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates">Workflow
 *      aggregates</a>
 */
@Entity
@Table(name = "LOAN_APPROVAL")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@NoSyncWithBPMS
public class Aggregate {

  /**
   * The natural id of the use case. Using a business identifier instead of a generated
   * one makes a workflow started twice for the same business case a detectable
   * duplicate.
   *
   * @see <a href="https://github.com/vanillabp/spi-for-java/wiki/The-workflow-aggregate#natural-ids">Natural ids</a>
   */
  @Id
  private String loanRequestId;

  /**
   * The request which started this workflow. A repetition of that request finds the aggregate by
   * it, and that is where its answer comes from.
   *
   * <p>
   * The attribute is unique, because the key of a request is kept for a limited time only. A caller
   * which repeats even later gets an error here, and not a second loan.
   * </p>
   */
  @Column(unique = true)
  private String requestId;

  /** The amount requested. */
  @Column
  private Integer amount;

  /** Filled by the business code the service task of the process triggers. */
  @Column
  private Integer creditRating;

}
