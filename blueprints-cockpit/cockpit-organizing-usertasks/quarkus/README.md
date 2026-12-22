![Header](./readme/vanillabp-headline.png)

# Organizing user tasks

[![Apache License V.2](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)

Your workflow module reports its user tasks to the
[VanillaBP Business Cockpit](https://github.com/vanillabp/business-cockpit). The details of a
user task decide who sees it, who gets it, who must not get it, who hears about it, by when it
is due and who may still read it later. The documentation describes each of these values on
its own. This blueprint shows how they work together in one running workflow module.

1. [What this blueprint shows](#what-this-blueprint-shows)<br>
   The aspect this blueprint explains, and why it is done this way.
2. [Delta to the base blueprint](#delta-to-the-base-blueprint)<br>
   What differs from the base blueprint, file by file.
3. [Running it](#running-it)<br>
   How to build it, start it and walk through it.
4. [How it works](#how-it-works)<br>
   The files which matter, in the order they are used.
5. [Documentation](#documentation)<br>
   Where the reference documentation answers the rest.
6. [Noteworthy & Contributors](#noteworthy--contributors)<br>
   Who develops VanillaBP.
7. [License](#license)<br>
   The terms under which you may use this code.

Each section below starts with the question it answers. Read the one you have.

## What this blueprint shows

![The loan approval process: the advisor calls the customer, the risk team assesses the risk, an approver decides; a message boundary event on the call leads back into the same task](docs/loan_approval.png)

An advisor requests a loan for a customer. The advisor calls the customer back, a member of the
risk team assesses the risk, and an approver decides. If the customer gets another advisor
while the call is still open, the call moves to the new advisor.

All three user tasks are described in `WorkflowTaskHandler`, one `@UserTaskDetailsProvider`
method per task definition. Everything they report is read from the workflow aggregate.

The demo users have the password `demo`:

|  User   |          What they may do          |
|---------|------------------------------------|
| `alice` | request loans, call customers      |
| `erin`  | request loans, call customers      |
| `lea`   | hand a customer to another advisor |
| `bob`   | assess risks                       |
| `carol` | assess risks and approve loans     |
| `dave`  | approve loans                      |

### Who caused this? The initiator

Every report names an initiator, and the cockpit does not notify that user about the report.
No BPMS records who pressed a button, and the security context of the request is gone when the
report is built. So `Service` writes the user into `Aggregate#lastActionBy` with every action:
requesting the loan, completing a task, the call which did not reach the customer, the change
of the advisor. The details providers read it back with `setInitiator(...)`.

`loan-approval.yaml` says `initiator-source: by-application`. A report without an initiator then
fails, together with the work which caused it. That is on purpose: a case which cannot say who
started it stays that way for good.

So `alice` gets no notification about "Call customer". She requested the loan a second ago and
knows that the call is next.

### Who may take the task? Candidate groups

"Assess risk" is reported with the candidate group `LOAN_APPROVAL_ASSESS_RISK`. That is the
constant `Permission.ASSESS_RISK`, and the same constant protects the endpoints of the form. So
the cockpit offers the task to exactly the people the form lets in. There is one constant per
kind of task, used on both sides. A second list for the cockpit would drift apart from the
first.

### Does the task belong to one person? The assignee

"Call customer" belongs to the advisor of the customer. The business knows who that is, so the
task gets `alice` as its assignee. The other two tasks have no assignee. Any member of the group
may take them, and the first one who takes it in the cockpit becomes the assignee.

Give a task an assignee when the aggregate can name the person, because the case belongs to
somebody: the advisor of a customer, the clerk who handles a claim. Leave it open when the work
belongs to a team. An assignee needs something in the aggregate which names the person, here
`Aggregate#advisor`.

"Call customer" also has a candidate group. A colleague can take the task over in the cockpit,
for example while `alice` is ill.

### Who must not take it? Four eyes

`carol` may assess risks and approve loans. If she assessed the risk, she must not approve the
same loan. "Approve loan" reports her in `excludedCandidateUsers`, read from
`Aggregate#riskAssessedBy`. The cockpit does not offer her the task, although her group says it
could.

The cockpit is not the only way to call an endpoint. So the module checks the same thing: her
form says `editable: false`, and `Service#decide` refuses her approval with 403.

### Who hears about it? `NotificationDelivery`

Each task sets how the cockpit notifies the people who may work on it:

|     Value     |      Task       |                                             Why                                              |
|---------------|-----------------|----------------------------------------------------------------------------------------------|
| `USER_CONFIG` | "Call customer" | routine work; each user decides in the cockpit whether they want a mail. This is the default |
| `SUPPRESS`    | "Assess risk"   | the risk team works from a shared mailbox, and the module writes there itself                |
| `FORCE`       | "Approve loan"  | the bank promised the customer an answer by a date, so nobody may miss the task              |

How to choose: `SUPPRESS` when your module sends its own message about the task, because two
messages about one thing teach people to ignore both. `FORCE` when a missed task costs money or
breaks a promise, and a user's setting must not hide it. `USER_CONFIG` for everything else.

### By when is it due? `dueDate`

Each due date is a rule of the bank, read from `loan-approval.yaml` and counted from
`Aggregate#requestedAt`: one day for the call, two days for the risk assessment. The approval is
due on `Aggregate#answerPromisedBy`, the date the bank promised the customer. That date is
written once, when the loan is requested, so it stays the same whatever happens on the way.

The task list of the cockpit is sorted by the due date first, then by the time a task was
created. A task without a due date is listed before every task which has one. So give every
task a due date, or none of them.

### When does it come back? `followUpDate`

`alice` calls and does not reach the customer. The form sends
`POST .../call-customer/{taskId}/not-reached`. The task stays open, but it gets a follow-up
date: 9 o'clock on the next morning, in the zone of `loan-approval.yaml`. The task list leaves
it out of the open tasks until then. Nobody has to see a task they cannot work on today.

The BPMS does not notice any of this. So `Service` calls `Workflow#taskDetailsChanged`, which
calls `BusinessCockpitService#aggregateChanged(loanRequest, taskId)`. The cockpit adapter asks
the details provider again, and the cockpit gets the follow-up date.

### What does the list show? `details`

The details are the business data the columns of the task list show: customer, amount, credit
rating and advisor. The cockpit stores them with the task, so a column can be sorted and
filtered without asking the module.

### How does a title explain the task? Titles and templates

The default title is the name of the user task in the BPMN file. "Assess risk" says what to do,
but not for whom and how much. A list of fifty tasks called "Assess risk" makes people open each
form to know which one is urgent. A title which carries the context saves that.

The module reports every title in English and German, because `loan-approval.yaml` names both
in `i18n-languages`. The blueprint shows three ways to fill the titles:

- **A template per task definition.** "Assess risk" sets no title. The cockpit adapter renders
  `loan-approval/business-cockpit-templates/loan_approval/assessRisk/task-title.ftl`, and
  `task-title_de.ftl` for German: "Assess the risk of 5000 EUR for Jane Roe". Without the German
  file, the English one would serve both languages.
- **A template name from the code.** After a failed call, "Call customer" sets the title
  `call-again.ftl` for both languages. That template is in the directory of the task, next to
  `task-title.ftl`, and says "Call Jane Roe again, attempt 2".
- **Text from the code.** "Approve loan" sets one text per language with
  `setTitle(Map.of("en", ..., "de", ...))`. That is enough for a title of one line. A title set
  in code needs a text for every language of `i18n-languages`.

Every template reads what the provider passed to `setTemplateContext`: here the record
`TitleContext`, not the aggregate. A template then sees only what it needs.

Five texts can come from a template: `task-title.ftl`, `task-definition-title.ftl`,
`workflow-title.ftl`, `task-fulltext-search.ftl` and `workflow-fulltext-search.ftl`. The
adapter looks in the directory of the task definition first, then in the one of the process,
then in the one of the module. A template directly in `business-cockpit-templates/` serves
every task of the module. This blueprint has the title and the search text of the case there, and the search
text of every task.

The templates are part of the module, so they are in the module's default directory
`src/main/resources/loan-approval/business-cockpit-templates/`. The cockpit adapter finds them
there without any key. All templates of the module are in that directory, also those which
belong to no task, like `task-fulltext-search.ftl`. The directory of the process,
`loan_approval/`, and the directories of the task definitions are inside it. Do not set
`template-loader-path`: a key moves the cockpit away from the default directory.

### How is a task found? `detailsFulltextSearch`

A customer calls the bank and gives their phone number. No column shows it. The search box of
the task list still finds the task, because `task-fulltext-search.ftl` writes the phone number
into the search text. The search looks only in that text. Data which is not in it cannot be
found.

### Where does the task open? `uiUriPath`

The forms of a module are usually loaded into the cockpit, from `ui-uri-path` in
`loan-approval.yaml`. That is the default of every task of the module. "Call customer" is
different: advisors call from the CRM. So its provider sets the address of the CRM page for this
loan request. A path which starts with `https://` is opened as it is.

### The task has to go to somebody else: end it and enter it again

The cockpit reads the assignee, the candidates and the excluded candidates once, when it stores
the task for the first time. A later report does not move a task to other people. Otherwise a
report could take a task away from somebody who is working on it.

`lea` hands the customer to `erin`. The module writes `erin` into `Aggregate#advisor` and
correlates the message `AdvisorChanged`. The boundary event on "Call customer" ends the task and
leads back into it. The BPMS creates a new task, and its first report names `erin` as assignee
and `lea` as initiator. The handler of the old task gets `CANCELED`.

### Who may still read it later? Admitted users

`bob` opens the risk assessment to work on it. The controller writes him into `Task#editors`,
and `Workflow#taskDetailsChanged` tells the cockpit. The details provider reports the editors
as `admittedUsers`. Half a year later `bob` works in another team and has lost the authority.
The cockpit still shows him the task, so he can read what he decided.

That is only worth something if the form lets him in as well. Otherwise the cockpit shows the
task and the form answers 403. So the endpoint which reads the form allows two ways in:

```java
@PermissionsAllowed(UserTaskAccess.READ_ASSESS_RISK)
public AssessRiskForm getAssessRiskForm(String loanRequestId, String taskId)
```

`UserTaskAccess` is an ordinary bean. Its method with
`@PermissionChecker(READ_ASSESS_RISK)` lets in a user with the role of the task, or a user who
worked on it before. Quarkus hands it the parameters of the endpoint by their names. It reads the
editors of the task and nothing else of the case. The provider and the check read the same list. A second list would drift apart.

The controller knows which way let the user in. With the authority, `bob` gets the form to work
on it, `editable: true`, and is written into the editors. As an earlier editor, he gets it to
read, `editable: false`. Completing a task always needs the authority. The cockpit decides none
of this. It lists the task and opens the form.

An editor is written when the form is delivered for work, because that is where somebody really
sees the task. A user who only holds the authority and never opened the form has nothing to
read back.

### Who may open the case? `accessibleToGroups`

The workflow details provider reports the authorities of the module as the groups which may
open the case. It sets the initiator as well. With `initiator-source: by-application`, a
workflow report needs one like a task report does.

## Delta to the base blueprint

Compared to [`cockpit-usertasks-in-the-application`](https://github.com/vanillabp-blueprints/cockpit-usertasks-in-the-application-quarkus):

|                                           File                                           |                                                                                                                            What is different                                                                                                                             |
|------------------------------------------------------------------------------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `loan_approval.bpmn`                                                                     | three user tasks in a row; a message boundary event on "Call customer" which leads back into it; no parallel branches                                                                                                                                                    |
| `WorkflowTaskHandler.java`                                                               | a `@UserTaskDetailsProvider` method per task definition, and a `@WorkflowDetailsProvider` method                                                                                                                                                                         |
| `Aggregate.java`                                                                         | who caused the last change, the advisor, the promised date, who assessed the risk; no multi-instance list                                                                                                                                                                |
| `Task.java`                                                                              | `editors`, who worked on the task                                                                                                                                                                                                                                        |
| `CallCustomerTaskData.java`                                                              | new: the attempts and the follow-up date of a call                                                                                                                                                                                                                       |
| `ApproveLoanTaskData.java`                                                               | new: the decision                                                                                                                                                                                                                                                        |
| `CheckDocumentTaskData.java`                                                             | gone, there is no document check                                                                                                                                                                                                                                         |
| `TaskData.java`                                                                          | names the three kinds of task data of this process as subtypes                                                                                                                                                                                                           |
| `AggregateRepository.java`                                                               | reads the editors of one task                                                                                                                                                                                                                                            |
| `UserTaskAccess.java`                                                                    | new: lets an earlier editor read a form, with a permission checker per form                                                                                                                                                                                              |
| `UserTaskFormController.java`                                                            | implements the forms of three tasks; GET with `@PermissionsAllowed`, which lets in the role or an earlier editor; `editable` says which; POST with `@RolesAllowed` completes; no PUT                                                                                     |
| `Service.java`                                                                           | writes the user with every action; the four-eyes check; the call which did not reach the customer; the change of the advisor                                                                                                                                             |
| `Workflow.java`                                                                          | correlates `AdvisorChanged`; `taskDetailsChanged` calls `BusinessCockpitService#aggregateChanged`                                                                                                                                                                        |
| `ApiController.java`                                                                     | the start takes the customer and the advisor from the login; a GET hands a customer to another advisor                                                                                                                                                                   |
| `loan-approval/openapi/loan-approval.yaml`, `loan-approval/openapi/user-task-forms.yaml` | the parameters of the start and the change of the advisor; three forms with `editable` and the editors of a task, the call which did not reach the customer, no PUT                                                                                                      |
| `Permission.java`                                                                        | one role per kind of task, used as candidate group as well, and two for starting and for handing over                                                                                                                                                                    |
| `loan-approval.yaml`                                                                     | the rules about time, the address of the CRM, and what the cockpit has to know about the module                                                                                                                                                                          |
| `LoanApprovalProperties.java`                                                            | the rules about time and the address of the CRM, instead of the list of documents to check                                                                                                                                                                               |
| `loan-approval/business-cockpit-templates/*.ftl`                                         | new: the templates of the titles and the search texts                                                                                                                                                                                                                    |
| `application.yaml`                                                                       | six demo users with HTTP basic authentication, and where the reports go: the dev shell simulator                                                                                                                                                                         |
| `application-camunda7.yaml`, `application-operaton.yaml`, `application-cibseven.yaml`    | no JSON format and no SPIN plugin, in the application and in the test: no list of documents is stored in the engine                                                                                                                                                      |
| `OrganizingUserTasksIT.java`                                                             | replaces `LoanApprovalIT` and `UserTaskFormSecurityIT`: one test per pattern, which checks what the cockpit was told, and the proof that tasks and their data are loaded only when read                                                                                  |
| `RequestsFromAnotherSiteTest.java`                                                       | sends the call which did not reach the customer, a POST without a body, instead of a saved draft                                                                                                                                                                         |
| `LoanApprovalIT.java`, `UserTaskFormSecurityIT.java`                                     | deleted, `OrganizingUserTasksIT.java` takes their place                                                                                                                                                                                                                  |
| `dev-shell-simulator.yaml` (test)                                                        | new: the demo users of the dev shell simulator, with the roles of the module as groups                                                                                                                                                                                   |
| `CockpitSimulator.java`                                                                  | new: starts the dev shell simulator of the cockpit for the test, and reads the reports back from it                                                                                                                                                                      |
| `loan-approval/pom.xml`                                                                  | `business-cockpit-quarkus-support`, Freemarker and Quarkus security; the cockpit adapter next to the BPMS adapter; the simulator for the test; the client of the simulator's own paths, generated for the test from the OpenAPI file in `dev-shell-simulator-api-client` |
| `application/pom.xml`                                                                    | the cockpit adapter next to the BPMS adapter in every profile, and the users of its configuration                                                                                                                                                                        |
| `pom.xml`                                                                                | the versions of the cockpit, of its adapter for Camunda 8 and of Freemarker; no engine versions for the JSON format                                                                                                                                                      |
| `LoanApprovalModuleDetails.java`                                                         | new: names the groups which see the module in the cockpit, the four authorities which are candidate groups of its user tasks and groups of its cases                                                                                                                     |

Drafts work as in the base blueprint and are left out here, so the forms have no PUT.

The rest is the same as in the base blueprint. The tasks and their data are loaded lazily,
and `Service` carries `@Transactional` on the class. Quarkus keeps no database session open
while it writes a response, so every read happens in a transaction of the service.
`BcUnknownTaskException` and `BcTaskNotOpenException` of the cockpit's
`business-cockpit-quarkus-support` say what is wrong with a task id. The same library brings the
mappers which answer both with 404. Quarkus finds them in the index of the library, so
`UserTaskFormController` needs nothing for it. The details providers run inside the transaction of VanillaBP, so they
may read the tasks.

## Running it

Requires a JDK 21 or newer. Camunda 7 is embedded, so nothing else has to run:

```bash
mvn install verify
```

That runs the integration test, which starts the dev shell simulator of the cockpit itself. To
run it on another BPMS, pick another Maven profile. Not one line of Java changes:

```bash
mvn install verify -Poperaton
mvn install verify -Pcibseven
mvn install verify -Pcamunda8
```

Camunda 8 is a remote engine, so a cluster has to run. Its address and everything else
specific to that engine are in its profile file
`application/src/main/resources/application-camunda8.yaml`. The module's own test has a copy.

To run the application, start the dev shell simulator first. It stands in for the cockpit and
listens on port 8079. The build downloads its runnable JAR to `loan-approval/target/`:

```bash
java -jar loan-approval/target/dev-shell-simulator.jar \
  --spring.config.additional-location=loan-approval/src/test/resources/dev-shell-simulator.yaml
```

Start the application in a second terminal:

```bash
mvn -pl application quarkus:dev
```

`quarkus:dev` opens a debug port, 5005. If a second application runs in dev mode on the same
machine, both want that port. Start the second one with `-Ddebug=false`, or give it a port of
its own with `-Ddebug=5006`.

Start a loan approval. The browser asks you to log in. Take `alice` with the password `demo`:

```
http://localhost:8080/loan-approval/api/start?amount=5000&customer=Jane%20Roe
```

The log shows the address of each form when its task opens. Open it as a user who may work on
the task, and the form says `editable: true`. Completing a task is a POST, and that is the job
of a form. This blueprint has no forms, so `curl` stands in for one:

```bash
curl -u alice:demo -X POST http://localhost:8080/loan-approval/api/0f7c…/call-customer/1a2b…/not-reached
curl -u alice:demo -X POST -H 'Content-Type: application/json' -d '{"note":"wants it soon"}' \
  http://localhost:8080/loan-approval/api/0f7c…/call-customer/1a2b…
curl -u carol:demo -X POST -H 'Content-Type: application/json' -d '{"riskAcceptable":true}' \
  http://localhost:8080/loan-approval/api/0f7c…/assess-risk/3c4d…
curl -u carol:demo -X POST -H 'Content-Type: application/json' -d '{"approved":true}' \
  http://localhost:8080/loan-approval/api/0f7c…/approve-loan/5e6f…
```

The last one answers 403, because `carol` assessed the risk. `dave` may approve. To hand the
customer to `erin` while the call is open, log in as `lea`:

```
http://localhost:8080/loan-approval/api/0f7c…/change-advisor?advisor=erin
```

What the cockpit got is in the log of the simulator, and in its API at
`http://localhost:8079/official-api/gui/api/v1/usertask/{taskId}`. The last report about a task,
with the excluded candidates, the admitted users and the kind of notification which that API does
not show, is at `http://localhost:8079/simulator-api/usertask/{taskId}/report`.

## How it works

|                                                        File                                                         |                                                                      Role                                                                       |
|---------------------------------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------|
| `loan-approval/src/main/resources/loan-approval/processes/camunda7/loan_approval.bpmn`                              | the process: three user tasks, each with its task definition, and the boundary event which hands over                                           |
| `.../loanapproval/WorkflowTaskHandler.java`                                                                         | the `@WorkflowTask` methods, and how each user task is organized in the cockpit                                                                 |
| `.../loanapproval/Service.java`                                                                                     | writes who did what into the aggregate, and refuses an approval by the user who assessed the risk                                               |
| `.../loanapproval/Workflow.java`                                                                                    | `ProcessService` and `BusinessCockpitService`, the only place either is used                                                                    |
| `.../loanapproval/UserTaskFormController.java`                                                                      | the endpoints of the forms; GET lets in the authority or an earlier editor, POST needs the authority                                            |
| `loan-approval/src/main/resources/loan-approval/openapi/user-task-forms.yaml`                                       | the contract of the forms, from which the build generates `UserTaskFormsApi` and its classes                                                    |
| `.../loanapproval/UserTaskAccess.java`                                                                              | the permission checkers of the forms: the role of the task, or a user who worked on it before                                                   |
| `.../loanapproval/model/Aggregate.java`                                                                             | everything the details providers read                                                                                                           |
| `.../loanapproval/model/usertask/Task.java`                                                                         | one user task, with its editors                                                                                                                 |
| `.../loanapproval/config/Permission.java`                                                                           | the roles, which are the candidate groups as well                                                                                               |
| `loan-approval/src/main/resources/loan-approval/loan-approval.yaml`                                                 | the rules about time and the keys of the cockpit                                                                                                |
| `loan-approval/src/main/resources/loan-approval/business-cockpit-templates/loan_approval/assessRisk/task-title.ftl` | the title of "Assess risk", with `task-title_de.ftl` next to it                                                                                 |
| `loan-approval/src/test/.../OrganizingUserTasksIT.java`                                                             | one test per pattern                                                                                                                            |
| `loan-approval/src/test/.../CockpitSimulator.java`                                                                  | runs the dev shell simulator, and reads what the module reported from it, for the assertions                                                    |
| `.../loanapproval/config/LoanApprovalModuleDetails.java`                                                            | names the groups which see the module in the cockpit: the four authorities which are candidate groups of its user tasks and groups of its cases |

The order of events: the advisor starts a loan approval. `Service#request` writes the advisor as
the advisor of the customer and as the last one who acted. The BPMS rates the loan and creates
"Call customer". The handler adds a `Task` to the aggregate. The cockpit adapter builds the
report of the task: it calls `callCustomerDetails`, which reads the aggregate. The report goes
through the outbox, so a cockpit which is down loses nothing.

Every later report asks the provider again. A report caused by the BPMS comes by itself: a task
created, completed or canceled. A report about something the BPMS does not notice comes from
`Workflow#taskDetailsChanged`: a follow-up date, a new editor.

A details provider only reads. VanillaBP does not save the aggregate after a provider ran, and
a provider which changed something would compete with the writes of the workflow.

The integration test runs the module with its real cockpit adapter. It starts the dev shell
simulator of the cockpit as a process of its own, and points `vanillabp.cockpit.rest.base-url`
at it, in `OrganizingUserTasksIT.ReportToTheSimulator`, before Quarkus starts the module. It
calls the beans of the module as different users. `TestLogin` of
`business-cockpit-quarkus-support-test` stands in for the login of an application. Like such a
login, it runs the permission checkers of the module for the user, and the test logs the user
out after each test. The official API of the cockpit does not show the excluded candidates, the admitted users
and the kind of notification. The simulator keeps them anyway, and it answers the last report
about a user task, as the module sent it, at `/simulator-api/usertask/{id}/report`. The test
asserts on that report. What a user of the cockpit sees, such as the end of a task or the
workflow, it reads from the official API. Maven downloads the runnable JAR of the simulator to
`target/` before the integration tests run, and the test writes the simulator's log to
`target/dev-shell-simulator.log`.

## Documentation

- [Organizing user tasks](https://github.com/vanillabp/business-cockpit/wiki/Reporting-workflows-and-user-tasks#organizing-user-tasks): assignee, candidates, excluded candidates, admitted users, dates and notifications
- [Who caused it: the initiator](https://github.com/vanillabp/business-cockpit/wiki/Reporting-workflows-and-user-tasks#who-caused-it-the-initiator): the one value you have to answer
- [Reporting a change from your own code](https://github.com/vanillabp/business-cockpit/wiki/Reporting-workflows-and-user-tasks#reporting-a-change-from-your-own-code): `BusinessCockpitService#aggregateChanged`
- [Templates](https://github.com/vanillabp/business-cockpit/wiki/Templates): where a template is looked for, languages, the template context
- [Configuration](https://github.com/vanillabp/business-cockpit/wiki/Configuration#what-a-workflow-module-tells-the-cockpit): what a workflow module tells the cockpit
- [`cockpit-usertasks-in-the-application`](https://github.com/vanillabp-blueprints/cockpit-usertasks-in-the-application-quarkus): the base, a row per user task and an authority per form
- [`cockpit-user-task-backend`](https://github.com/vanillabp-blueprints/cockpit-user-task-backend-quarkus): how a form reaches the workflow module through the cockpit

This blueprint is developed in the monorepo
[`blueprints`](https://github.com/vanillabp-blueprints/blueprints). This repository is a
read-only mirror, **issues and pull requests belong there.**

## Noteworthy & Contributors

[VanillaBP](https://www.github.com/vanillabp/spi-for-java) was developed by [Phactum](https://www.phactum.at) with the
intention of giving back to the community as it has benefited the community in the past.

![Phactum](./readme/phactum.png)

## License

Copyright 2026 Phactum Softwareentwicklung GmbH

Licensed under the Apache License, Version 2.0
