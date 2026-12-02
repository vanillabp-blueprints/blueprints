package blueprint.workflowmodule.loanapproval.config;

import java.util.List;

import io.vanillabp.spi.cockpit.workflowmodules.WorkflowModuleDetailsProvider;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Says who sees this workflow module in the Business Cockpit: the members of the group
 * {@value #ACCESS_GROUP}.
 *
 * <p>
 * The user tasks of this blueprint name no candidate group, so every user finds them in the task
 * list. But only a member of this group gets their forms. The group is the one of the demo user
 * in {@code dev-shell-simulator.yaml}, who works on the tasks. A module whose user tasks name
 * candidate groups names each of them here, so every candidate may open the form of their task.
 * </p>
 *
 * <p>
 * The cockpit adapter asks this bean when the module registers with the cockpit, and the
 * registration carries the groups. A cockpit user interface loads the forms and pages of a module
 * only for a user who may see the module. A module without such a bean, or with an empty list,
 * names no group, and the cockpit hides it from every user. Then nobody gets a form, although the
 * tasks are still in the task list. So the module brings this bean itself.
 * </p>
 *
 * <p>
 * The bean decides nothing about the task list and the case list. Whether a user sees a task or
 * a case is decided for each of them, from what the cockpit adapter reported about it. And it does
 * not protect the endpoints of the module. An application which names the groups differently, for
 * each customer for example, takes them from its configuration here.
 * </p>
 *
 * @see <a href=
 *      "https://github.com/vanillabp/business-cockpit/wiki/Security#who-sees-which-workflow-module">Who
 *      sees which workflow module</a>
 */
@ApplicationScoped
public class LoanApprovalModuleDetails implements WorkflowModuleDetailsProvider {

  /**
   * The id of this workflow module, as in {@code META-INF/workflow-module}.
   */
  public static final String WORKFLOW_MODULE_ID = "loan-approval";

  /** The group whose members see this workflow module in the cockpit. */
  public static final String ACCESS_GROUP = "RISK_ASSESSMENT";

  @Override
  public String getWorkflowModuleId() {

    return WORKFLOW_MODULE_ID;

  }

  @Override
  public List<String> getAccessibleToGroups() {

    return List.of(ACCESS_GROUP);

  }

}
