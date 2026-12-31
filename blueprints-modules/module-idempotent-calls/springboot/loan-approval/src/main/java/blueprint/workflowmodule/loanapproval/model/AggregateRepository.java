package blueprint.workflowmodule.loanapproval.model;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AggregateRepository extends JpaRepository<Aggregate, String> {

  /**
   * Finds what a request started, when the same request comes again.
   *
   * @param requestId The id of the request.
   * @return The loan approval this request started.
   */
  Optional<Aggregate> findByRequestId(
      String requestId);

}
