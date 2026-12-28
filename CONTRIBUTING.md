# Contributing

Thanks for improving the VanillaBP blueprints. This page describes the rules a blueprint has to
follow. The reason behind them is always the same: people read a blueprint more often than they
run it, and both developers *and* AI agents read it.

## From a bug to a pull request

Found a bug? You can hand it to a coding agent.

1. Clone [`development-workspace`](https://github.com/vanillabp/development-workspace) with
   `git clone --recurse-submodules`. It holds the VanillaBP repositories side by side. Its
   `.claude/skills` folder holds the skills Claude Code reads when it starts at the root of the
   workspace.
2. Start your coding agent at the root of the workspace and describe the bug: what you did, what
   you expected and what happened instead.
3. The agent builds a scenario which reproduces the bug, looks for the cause and fixes it. Then it
   pushes a branch to your fork and opens a pull request from there.
4. The VanillaBP team reviews the pull request and merges it.

You need a GitHub account, the GitHub CLI logged in with `gh auth login`, a fork of the repository
you change (the agent can create it with `gh repo fork`), and Java 21, Maven and Docker for the
build. The submodules are cloned over SSH. If GitHub has no SSH key of yours, run
`git config --global url."https://github.com/".insteadOf "git@github.com:"` before you clone. If
the bug is in a repository the workspace does not hold, the agent clones it next to the others.
Before it opens the pull request, the agent follows the `CONTRIBUTING.md` and the `AGENTS.md` of
the repository it changes, where it has one.

## Prerequisites

- JDK 21 or newer; the workflows use 25, and every blueprint compiles for Java 21
- Git; Maven is provided by the wrapper (`./mvnw`)

## Where changes go

Issues and pull requests are handled in this repository. The repositories of the single
blueprints below `vanillabp-blueprints` are mirrors which CI writes. Changes pushed there are
lost.

## Rule 1: every blueprint builds on its own

A blueprint is split into a repository of its own, and people clone it from there. So its POM
must not depend on anything which only exists in this monorepo:

- **Do not** use the root POM as a Maven parent. Blueprints use the parent their platform needs
  (Spring Boot's `spring-boot-starter-parent`, Quarkus' BOM import).
- **Do not** rely on properties, dependency management or plugin management declared here.
- Declare versions, the VanillaBP BOM import and the BPMS (business process management system)
  profiles in the blueprint's own POM.
- Give the blueprint a groupId of its own, `io.vanillabp.blueprint.<blueprint-id>-<platform>`,
  which is the name of its repository. Every blueprint names its Maven modules after the same
  use case, and the two platform twins give them the same names. Without the platform in the
  groupId, the aggregator sees two modules called `loan-approval` and refuses to build.

The price is duplication between blueprints, and we pay it on purpose. A reader must be able to
understand a blueprint from the files in front of them. CI keeps the copies from drifting
apart.

The root POM collects the blueprints (`<modules>`) and checks the formatting of the whole
repository. It does nothing else.

### The rule against adapters is copied, too

The rule which keeps adapters out of a workflow module is a Maven Enforcer execution with the
id `no-adapter-in-a-workflow-module`. `AGENTS.md` says what it checks. It sits in the POM of
each blueprint and not in the root POM, for the reason above. In a blueprint with an
application module, the parent POM declares it and the application switches it off with
`<phase>none</phase>`. A blueprint without an application declares it and keeps it on.
`module-standalone` has no such rule, because its application is the workflow module.
`bin/check_enforcer_rule.py` compares every copy with the one in the root POM of
`module-single`. An old copy fails no build, so nothing else would notice it.

## Rule 2: a blueprint shows one aspect

`module-single` is the base blueprint. All `bpmn-*` blueprints share its structure and only add
their own aspect. Keep the delta small. Let the `README.md` explain the delta, not the whole
application.

Use the same package and file structure everywhere. Then understanding one blueprint means
understanding all of them:

```
<base-package>.<usecase>
├── ApiController.java               <- driving adapter: HTTP calls in, implements the
│                                       interface generated from the OpenAPI file (Rule 7)
├── Service.java                     <- business code, never touches VanillaBP
├── Workflow.java                    <- outgoing: the application tells the process
├── WorkflowTaskHandler.java         <- incoming: the process tells the application
├── config/                          <- configuration and wiring
│   └── <UseCase>Properties.java
└── model/
    ├── Aggregate.java
    └── AggregateRepository.java
```

Configuration and wiring go into the sub-package `config`: properties classes, auto-configurations,
bean name generators, Quarkus producers whose only job is configuration. A reader who opens the
package of the use case then sees the use case and not the wiring. A scan in a class of `config`,
such as `@ComponentScan`, `@EntityScan` or `@EnableJpaRepositories`, must name the package of the
use case, for example with `basePackageClasses = Service.class`. Without it, the scan only
searches `config`.

Every workflow of a module lives below the package of that module. A second process of the
module gets a package of its own below it, for example `loanapproval.ratewatch` and not
`ratewatch`. A package next to the module would clash with a workflow module of that name.

A workflow module wires itself. On Spring Boot it brings an auto-configuration,
`config/<UseCase>AutoConfiguration`, registered in
`META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`. It scans the
package of the module for beans, and for the aggregate and its repository. The application is
in `blueprint.application`, which is not above any module, so its own component scan never
reaches one. In a real project a module comes from another team as a JAR, in a package the
application does not know. A blueprint whose application scanned the module would teach a
wiring which stops working there. On Quarkus nothing has to be done, because Quarkus finds the
beans of every JAR with a bean index and scans no packages. The tests of a module boot it the
same way: `TestApplication` scans nothing, and a test which needs a bean of its own test sources
names it with `@Import`. `module-standalone` is the exception, because there the application is
the workflow module.

`bin/check_module_resources.py` checks both rules in CI, next to the rule for resources below.
It reports a class of a workflow module outside the package of the module, and an application
class whose package is above the package of a workflow module.

Talking to a BPMS goes in both directions, and each direction gets its own class:

```
ApiController ──────────┐
                        ├──→ Service ──→ Workflow ──→ ProcessService     outgoing
BPMS ──→ WorkflowTaskHandler ──┘                                         incoming
```

`Workflow` is the only place where `ProcessService` is injected. `WorkflowTaskHandler` carries
`@WorkflowService` and every `@WorkflowTask` method, and it calls `Service`. If you merged the
two, the class would depend on `Service` while `Service` depends on it. Spring Boot rejects
such a circular bean reference at startup, unless you work around it with `@Lazy`. An interface
does not help, because the cycle is between beans, not types.

All four classes exist even where a blueprint only forwards through them, as in
`module-single`. Blueprints which need glue code, for example for message correlation or
asynchronous tasks, then only add methods. They do not have to restructure. That is why several
deltas can be combined.

The same applies to resources, and there it is not a matter of taste. Spring Boot and Quarkus
do not deploy a workflow module on its own, as a Java EE server can. All modules of an
application share one classpath, so two files at the same path clash, and one of them is never
read. Classes avoid this with a Java package per module. Resources avoid it with a directory
per module. So `src/main/resources` of a workflow module, and of a library which belongs to one,
holds only two entries: `META-INF/` and a directory named after the workflow module ID.
Everything else goes into that directory.

```
src/main/resources/
├── META-INF/
│   └── workflow-module                   <- contains 'loan-approval'
└── loan-approval/
    ├── loan-approval.yaml                <- the module's own configuration
    ├── openapi/loan-approval.yaml        <- the API of the use case (Rule 7)
    ├── business-cockpit-templates/       <- the templates of the Business Cockpit, if any
    └── processes/<adapter-id>/*.bpmn     <- one directory per adapter id
```

The frontends of the cockpit blueprints read the OpenAPI file from this path to generate their
client.

The application module is not a workflow module. It holds the modules together and has no
neighbours on the classpath, so its `application.yaml` and its other files stay at the top.
`module-standalone` counts as an application, because there the application is the workflow
module. `bin/check_module_resources.py` checks the rule in CI. It reports every other entry at
the top of the resources of a module which has no `application.yaml` or
`application.properties`.

Placeholders are the same in every blueprint, so a tool can replace them. Only the Maven
coordinates name the blueprint. Every `AGENTS.md` lists them in its table, with the values of
that blueprint:

|                    Placeholder                     |                                Meaning                                |
|----------------------------------------------------|-----------------------------------------------------------------------|
| `blueprint.workflowmodule`                         | base package                                                          |
| `blueprint.application`                            | package of the application, never above a workflow module             |
| `loanapproval`                                     | use case identifier, Java package                                     |
| `loan-approval`                                    | use case identifier, kebab case (workflow module ID, resources, REST) |
| `loan_approval`                                    | BPMN process ID                                                       |
| `LoanApproval`                                     | use case identifier, CamelCase (class names)                          |
| `LOAN_APPROVAL`                                    | use case identifier, upper snake case (table and collection names)    |
| `io.vanillabp.blueprint.<blueprint-id>-<platform>` | Maven groupId, and `<blueprint-id>` the artifactId of the root POM    |

Inside the classes, an injected bean is named after the role it plays there, not after its
type. A call then reads like a short sentence about the business case:

```java
// WorkflowTaskHandler.java
@Autowired
private Service loanApproval;

@WorkflowTask
public void retrieveCreditRating(final Aggregate loanRequest) {
  loanApproval.assessCreditRating(loanRequest);
}

// Workflow.java
@Autowired
private ProcessService<Aggregate> bpms;

public void loanRequested(final Aggregate loanApproval) {
  bpms.startWorkflow(loanApproval);
}
```

The same names are used in every blueprint:

|           Bean           |                  Name                   |
|--------------------------|-----------------------------------------|
| the use case's `Service` | the use case, singular: `loanApproval`  |
| `ProcessService`         | `bpms`                                  |
| `Workflow`               | `workflow`                              |
| the aggregate repository | what it stores, plural: `loanApprovals` |

A blueprint with another use case takes its own word, such as `rateWatch` or `nightlyReview`.
Where a parameter or a local variable would hide the field, give it a name from the domain. The
aggregate of a loan approval is `loanRequest`. Do not use `request` or `application` alone,
because both words already mean something else in IT. If a method name would repeat the field,
drop that part: `loanApproval.request(...)` and `loanApproval.get(id)`, not
`loanApproval.initiateLoanApproval(...)` and `loanApproval.getLoanApproval(id)`.

## Rule 3: usable in a browser, without tooling

You must be able to operate every blueprint with a browser alone:

1. The `README.md` documents **one** URL which starts the process.
2. At every wait state the handler logs the URLs to continue with: one complete, clickable URL
   for each possible next step.
3. No `curl`, no request body, no tool beyond the browser.

So every endpoint is a GET request, also the ones which change something: the start, the
completion of a user task and the callback which a surrounding system calls. A blueprint
without a user interface has GET requests only. The logged URLs are convenient for humans. They
also describe the state the process reached in a way an agent can read.

### Endpoints which a form calls

A form sends what the user entered, and that needs a request body. The user interface calls
these endpoints, not the user, so they are the one exception to the list above:

- The start and every view stay GET requests, and the handler logs their URLs.
- A form saves a draft with PUT and completes its task with POST. Both send JSON.
- A form endpoint names the business id of the case and the task id, for example
  `/loan-approval/api/{loanRequestId}/assess-risk/{taskId}`. The module checks that they belong
  together, and answers 404 if they do not. So a form never completes the task of another case
  by mistake.
- If the blueprint has no form of its own, its `README.md` shows the `curl` commands which stand
  in for one.

The exception covers only endpoints which a form, or a button of a page, calls. Every other
endpoint stays a GET request, also in a blueprint which has a user interface. The callback of a
surrounding system is one of them.

## Rule 4: no BPMS specifics

Blueprints only cover what `spi-for-java` and `adapter-platform-integration` provide. Anything
specific to a BPMS belongs in that adapter's wiki. This works because switching the BPMS is a
Maven profile, not a code change.

Reference documentation is linked, never copied.

The documentation of this repository follows the same rule. A blueprint shows that an
application needs no knowledge of the BPMS. A `README.md` which explains a BPMS says the
opposite. So the files here name a BPMS where a command needs the name, and nowhere else.
Everything a reader wants to know about one is in that adapter's own documentation.

### Configuration follows the same rule

`application.yaml` holds what every engine needs. Everything which belongs to one engine is in
the profile file of that engine, `application-<bpms>.yaml`. That file is in the application
module and, where a test needs it, in the workflow module's test resources. That is how
projects do it. It also makes a blueprint a starting point for a migration. Run with either
profile and either adapter, and the two configurations sit side by side. Nobody has to edit one
into the other.

**The profile is named once, on the Maven command line.** Every BPMS profile sets the property
`bpms`, and that property reaches the application in two ways:

- the build filters it into `application.yaml`, which activates the profile of that name
  (`spring.profiles.active` or `quarkus.config.profile.parent`, where the BPMS profile becomes
  the parent of the profile the application runs in),
- surefire and failsafe hand it to the tests as a system property.

So `mvn -P<bpms> install verify` and `mvn -P<bpms> -pl application spring-boot:run` need
nothing else, and nobody has to keep two flags in sync. On Quarkus the filtering is declared in
the application module's POM. It is limited to `application*.yaml` and to the `@...@`
delimiters. Quarkus does not filter resources by default, and `${...}` is its own expression
syntax.

A file for one BPMS is always shipped and only sometimes loaded. The file of one engine is also
in the JAR of a build for another one, where it does nothing. If you name an adapter id whose
adapter is not on the classpath, VanillaBP refuses to start, because that is a configuration
error. The profiles keep that from happening.

One setting has to say the same thing in every profile which uses an adapter:
`name-clash-avoidance`. It decides what the adapter calls a process, a message, a signal and an
error in the BPMS. So changing it while an application runs is a migration, not a setting.
Workflows started before would no longer be found. Leaving it out of one profile is enough to
change it, because then the default `by-adapter` applies there. The tests are no exception. A
module test runs under the BPMS profile of the build, but it reads the profile files of its own
source root. A test root without `application-<bpms>.yaml` runs that profile under the default.
Then it tests a configuration the blueprint does not ship. So a test root has a profile file
for every BPMS whose application profile names a mode. `bin/check_scoping_modes.py` compares
every profile of every source root of a blueprint, main and test, and fails on a difference. It reads
the file a workflow module ships as well, `<module-id>/<module-id>.yaml`, and a mode set for one
module or one workflow:

```bash
python3 bin/check_scoping_modes.py
```

No file shows an environment variable, and `VANILLABP_ADAPTERS_CAMUNDA7_NAMECLASHAVOIDANCE` would win
over every file. So the CI sets no `VANILLABP_*` variable which changes a mode. The address of the
Camunda 8 cluster is the only one it sets.

The script also checks that every profile which sets up a Camunda 8 adapter names `job-lease`. The
adapter has no default for this key and ends the start without it. A build shows that only after it
has started a cluster.

A Maven module which runs no BPMS has no BPMS profile to compare. The simulator of
`module-under-load` is such a module, and `MODULES_WITHOUT_A_BPMS` in the script names it.

It found `module-bpms-migration`, whose `camunda7` profile set `use-prefix` while its
`camunda8` profile named nothing. So the migration the blueprint shows lost the message of
every loan approval started before the switch. Later it found 42 test source roots which ran
`camunda7` under the default, while their applications ran `use-prefix`.
`module-bpms-migration` was one of them. A blueprint which really wants to show a change of
mode shows it the way the wiki does: as a migration with a second adapter id.

The script also compares the two twins of a blueprint. Each twin can agree with itself and
still run another mode than the other twin. The Quarkus twins of the `bpmn-*` blueprints did
that: they had no `application-camunda7.yaml`, so Quarkus ran Camunda 7 under the default while
Spring Boot ran `use-prefix`. An adapter which one twin uses and the other names nowhere counts
there under the default, if that twin has a Maven profile of the same name.

A second setting is written out in every `camunda8` profile, for a different reason:
`job-lease`. The Camunda 8 adapter has no default for it. On a cluster of the 8.10 line it
stops the boot while the key is missing. With a lease, the cluster only takes the answer of the
current activation. So a run whose lock ran out while it was working can no longer overwrite
what the newer run wrote. The blueprints write `use`. The cluster their builds start comes from
the Camunda client of the adapter, and that client is 8.10.10 or newer. On an 8.10 cluster older
than 8.10.10, a leased job can wait a whole `job-timeout` for nobody. The adapter then warns at
startup, so choose `do-not-use` there. `do-not-use` is also what every release line before 8.10
did. A job which was never leased can be leased at any time, but the cluster never takes a lease
off a job again. So moving from `do-not-use` to `use` costs nothing, and the other way does not
work. What a lease costs is in the
[wiki of the adapter](https://github.com/vanillabp/camunda8-adapter/wiki/Configuration#a-job-somebody-else-holds).

### A build without a profile runs on the default BPMS

A README shows `mvn verify` without `-P<bpms>`, so one BPMS profile, mostly `camunda7`, is
marked `<activeByDefault>true</activeByDefault>`. Maven switches such a profile off as soon as
any other profile of the same POM is active. That is fine for a profile the user names with
`-P`, because then the user names the BPMS as well. It is not fine for a profile which
switches itself on, through a property, a file, the JDK or the operating system. That happens
on every build where the condition holds, and nobody sees it. The module then has no BPMS
adapter, and its tests fail with "No VanillaBP BPMS adapter found". CI names a BPMS on every
build and does not notice.

So a POM with a profile which is active by default has no other profile with an
`<activation>` of its own. What such a profile would do goes into the plain build. The start
of the simulator in `module-simulator` and `module-under-load` is an example: it is part of the
plain build, and `-DskipTests` switches it off. Until the 15th of November 2026 the two
blueprints had it in a profile which was on unless `simulator.base-url` was given, and a build
without `-P<bpms>` failed there. `bin/check_default_profiles.py` checks every POM.

## Rule 5: the aspect is proven by a test

A blueprint ships an integration test which plays through the aspect it shows, with a simulator
for surrounding systems. It also ships a smoke test of the application. An agent uses that test
to check the code it generated. Without it, an agent cannot use a blueprint.

The workflow module is tested by running it. What that takes differs by platform. On Spring
Boot the test sources bring a minimal application (`TestApplication`) along. On Quarkus the
module is booted as the application under test, and needs nothing but a database in
`src/test/resources/application.yaml`. Assert on the **workflow aggregate**, never on the
engine. The aggregate is the only state which means the same on every BPMS. And **wait**
instead of asserting at once, because a remote BPMS gets to a task some time later.

### The image a test pins has to start everywhere

A test which starts a container names the version of the image. So a run says what it ran
against, and a new release cannot change the result overnight. The version has to start
everywhere the blueprint is built, and that is more than the CI runner. MongoDB 8.0 taught us
that. It refuses to start on a Linux kernel 6.19 or newer
([SERVER-121912](https://jira.mongodb.org/browse/SERVER-121912)) and ends with exit code 1. So
`persistence-mongodb` failed on a current machine, while CI stayed green on its older kernel.
The blueprint now runs `mongo:8.2`.

Read the version from a system property with the pinned one as its default:

```java
private static final String IMAGE = System.getProperty("mongodb.image", "mongo:8.2");
```

Then the next machine which needs another version passes `-Dmongodb.image=mongo:7.0`, and the
blueprint stays as it is. Where a platform starts the container for you, as Quarkus does with
its dev services, let it. The version then comes with the platform and moves with it.

## Rule 6: the service class says `@Transactional`

Every business service of a workflow module carries `@Transactional` on the class, not on its
methods. That is the class `Service`, and any other service class a blueprint has. A method
called by a workflow task already runs in the transaction VanillaBP opened for the task, and it
joins that transaction. The annotation still shows the reader that the method needs one.

A method which throws a `TaskException` gets an annotation of its own:
`@Transactional(noRollbackFor = TaskException.class)` on Spring Boot,
`@Transactional(dontRollbackOn = TaskException.class)` on Quarkus. VanillaBP commits the
transaction of a task for a `TaskException` on purpose, so the process can react to what the
method wrote. A plain `@Transactional` would mark that transaction for rollback, and VanillaBP
would fail the task. The attribute says this in the code, next to the `throw`.

The task handler never carries `@Transactional`. VanillaBP fails the boot if it does.

`persistence-custom` is the one exception. Its store is not part of a platform transaction. So
its service opens the unit of work itself and carries no annotation.

## Rule 7: every API is written as an OpenAPI file

Every HTTP interface of a blueprint is an OpenAPI file first. The build generates the Java code
from it with the `openapi-generator-maven-plugin`. Nobody writes a path, a parameter annotation
or a class for a request or an answer by hand. The file is the contract, and a reader, a
frontend and an agent read it without reading Java.

Where the file lives depends on who calls the API:

- An API which only people in a browser call, or only the TypeScript of the module's own user
  interface: `src/main/resources/<workflow-module-id>/openapi/<use-case>.yaml` in the module whose
  controller implements it. Its tag is the use case, so the interface is called `LoanApprovalApi`
  and is generated into the package `<use case package>.api`. Most `ApiController` classes
  implement such an API.
- The API of a workflow module which a Java client in the project calls as well, for example the
  test driver: a Maven module `<use-case>/gui-api` next to the workflow module, with the file
  `<use-case>.yaml` and the submodules `client` and `server`. The workflow module depends on
  `server`, and its `ApiController` implements the generated interface. The Java caller depends
  on `client`. The packages are `<use case package>.api.server` and
  `<use case package>.api.client`. `module-process-driver` shows it. A test of the module itself
  is no such caller. It generates a client of its own in the test scope, see below.
- An API with a Java client, such as a system around the application, its simulator or another
  module: a Maven module `<name>-api` with the file and two submodules. `client` generates what
  the caller uses, `server` generates the interface the other side implements.
  `module-simulator` shows it for the credit rating and for the e-signature service, which
  calls back.

Each platform has its own generator:

|  Platform   |                                 Generator and settings                                  |                     The controller                     |
|-------------|-----------------------------------------------------------------------------------------|--------------------------------------------------------|
| Spring Boot | `spring`, `interfaceOnly`, `requestMappingMode` `none`, `useResponseEntity` `false`     | a `@RestController` which implements the interface     |
| Quarkus     | `jaxrs-spec`, `interfaceOnly`, `returnResponse` `false`, `sourceFolder` `src/main/java` | a bean which implements the interface, without `@Path` |

A client is generated with the library `spring-http-interface`. On Quarkus, Quarkus REST takes
the paths and the parameters from the interface, so the resource class only carries its bean
annotation.

A client is built by the support library of the Business Cockpit, from keys, and the blueprint
writes no client configuration of its own: no check of the address, no timeouts, no
`HttpServiceProxyFactory`, no properties class. On Spring Boot the `client` module brings an
auto-configuration: an empty sub-interface of the generated one, imported with
`@ImportHttpServices` into an HTTP service group, and an `HttpServiceGroupPrefix` bean for its
keys. The application adds the dependency, sets the keys and injects the interface. The
`client` of a `gui-api` module adds `@ConditionalOnHttpServiceGroupAddress`, so its group is there
only if `<use-case>-gui-api.client.base-url` is set. Its caller, such as a test driver, is only in
a build for tests, and an application without the key still starts. On Quarkus
the adapter builds the client with `RestClients`. The keys live below `<system>.client`, for
example `credit-rating.client.base-url`, and never below `vanillabp`, so two workflow modules
which call the same system keep values of their own. A key of the adapter itself, such as a
callback address, is not below that prefix, because the support library stops the start for a
key below it which no setting reads. `module-simulator` shows both platforms. The calls of the
cockpit's GUI API, from a workflow module or from a test, go through the generated clients the
cockpit publishes, `official-gui-api-spring-boot-client` and `official-gui-api-quarkus-client`.
`cockpit-user-task-backend` shows them in its main code, the `CockpitSimulator` of every cockpit
blueprint in a test. A test may still build a client of a generated interface for one address
itself, because it runs outside of the application or next to it. The paths in the file are complete and the
server is `http://localhost:8080`. So the file names the URL a person types into the browser
(Rule 3), and the interface needs no path of its own.

A test which calls the module's own API generates a client from the same file, in the test scope:
an execution in the phase `generate-test-sources` writes it to `target/generated-test-sources`.
On Spring Boot it uses the library `spring-http-interface`, on Quarkus `jaxrs-spec`, whose
interface the REST client of Quarkus implements. The test then sends and reads the classes of the
file, and writes no path and no field as a string. A refused call throws, and the test asserts on
the status of that exception. It names that status and never writes it as a bare number. Where the
support library of the Business Cockpit answers, the test compares with the constant
`HTTP_STATUS_CODE` of its exception, for example
`BcTaskClaimedByAnotherUserException.HTTP_STATUS_CODE`. Every other status is a constant of the
platform: `HttpStatus.BAD_REQUEST` on Spring Boot, `Response.Status.BAD_REQUEST` on Quarkus.

The settings are in the POM of the module which generates. Where several modules generate, the
blueprint POM shares them in `pluginManagement`. The version is the property
`openapi-generator.version` of the blueprint POM. There is no shared parent (Rule 1).

An answer of a type the framework already has, such as `WorkflowHistory` of VanillaBP, is
described in the file and mapped to that type with `schemaMappings`. Then the controller hands
on what the framework returns, and the file still says what the JSON looks like.
`bpmn-history-and-diagram` does this.

The generated code is written below `target/`. It is not part of the blueprint, and
`bin/check_twin_diff.py` does not compare it.

A frontend of a cockpit blueprint generates its TypeScript client from the same file, with the
npm package `@hey-api/openapi-ts`. Its names follow the file like the Java names do: the tag
`user-tasks` becomes the class `UserTasksApi`, and each schema a type of the same name. A method
takes one object with all its parameters, and the body comes under the name of its schema:
`loanApproval.completeAssessRisk({ loanRequestId, taskId, assessRiskInput: { riskAssessment } })`.
It returns the data and throws when the answer is not a success. An error interceptor in
`src/shared/api.ts` turns such an answer into a `ResponseError`, which keeps its status. Nobody
writes a `fetch` call to the module API by hand. The generator is a Node program with no install
scripts, so the build of a frontend needs Node and nothing else: no Java and no Maven. A
frontend which calls an API of the cockpit, such as the dev shell of
`cockpit-process-driver-frontend`, keeps no copy of the cockpit's OpenAPI file. Its
`scripts/fetch-openapi.mjs` downloads the jar of the cockpit from Maven Central, in the version
the backend uses, and takes the file out of it. The skill `business-cockpit-creator` describes
the same way for the user interface of a cockpit. `openapi-ts.config.mjs` of the frontend holds
the options, and `package.json` pins the version exactly, because the 0.x line breaks things in
minor versions. The code is written to `src/generated/`, which git ignores, as `target/` is
ignored on the Java side.

The sources of a frontend import from another directory through the path aliases of its
`tsconfig.json`, never with `../`: `@loan-approval`, `@shared`, `@gui-client` (the client with
`api.ts`) and `@generated`. A directory which others import from has an `index.ts`. The build
reads the same aliases, and `scripts/check-imports.mjs`, the first step of `npm run build`, fails
on an import with `../`. The README of each frontend has the table of its aliases.

### Every path starts with the module

Every endpoint of a workflow module is below `/<workflow-module-id>/api/`. The id of the module
comes first, then `api`, then the rest, for example
`/loan-approval/api/{loanRequestId}/assess-risk/{taskId}`. No path of a module starts with
`/api/`. This holds for the endpoints of the forms, of the views and of a test driver alike.

If a module has one resource, its id follows `api` directly, as in the example. If a module
has more than one resource, a resource name follows `api`, in the plural:
`/loan-approval/api/loan-requests/{loanRequestId}` and `/loan-approval/api/nightly-reviews`.
Each blueprint does it one way for all its paths.

The reason is the Business Cockpit. The cockpit serves a module below `/wm/<workflow-module-id>/`
and forwards such a request to the `workflow-module-uri` of the module. That address ends with
`/<workflow-module-id>`, for example `http://localhost:8080/loan-approval`. So
`/wm/loan-approval/api/...` in the browser reaches `/loan-approval/api/...` of the application,
and no segment comes twice. Outside the cockpit, a person types the same path. The application
also sees from the first segment which module a request is for, for example when it secures the
API of one module.

An OpenAPI file which only the frontend in the cockpit reads may name the server
`/wm/<workflow-module-id>`, so its paths start with `/api/`. Then the controller puts
`/<workflow-module-id>` in front, on Spring Boot with `@RequestMapping`, on Quarkus with the
`@Path` of the class. `cockpit-user-task-backend` shows it.

## The test harness

Every blueprint needs the same for that. So it is written once and copied:

```
templates/test-harness/<platform>/
├── workflow-module/         -> <maven-module>/src/test/java/blueprint/workflowmodule/
│   ├── TestApplication.java     boots the workflow module for its test through its
│   │                            auto-configuration, and scans nothing (Spring Boot only)
│   ├── WorkflowModuleTest.java  base class: waiting for a workflow to make progress
│   ├── Simulator.java           base class of a stand-in for a surrounding system
│   └── SuppressOutputExtension.java
│                                shows the output of a test only if it fails
└── application/             -> <maven-module>/src/test/java/blueprint/application/
    └── ApplicationSmokeTest.java
```

The two platforms have a set each. The sets differ where the platform does. A Quarkus workflow
module needs no application class to be booted. And every Quarkus test class carries
`@QuarkusTest` itself, instead of inheriting it from the base class.

`WorkflowModuleTest` knows two deadlines. `TIMEOUT`, one minute, is for what VanillaBP and the
blueprint do themselves. `SCHEDULER_TIMEOUT`, two minutes, is for a step which waits for a
timer of the model. The scheduler of the engine fires the timer, and on a busy machine every
build shares its threads. A test passes the longer deadline to `awaitAggregate` only for the
steps which wait for a timer.

`TIMEOUT` is one minute so that one retry of the outbox fits in. On Camunda 7 two engine
commands for the same workflow may collide, for example a message correlation and the
completion of a user task. The engine rejects one of them with an optimistic locking error,
and the outbox tries it again after `vanillabp.outbox.attempt-frequency`, thirty seconds by
default. With a deadline of thirty seconds this expected collision failed tests by a fraction
of a second. The second retry comes another minute later, so a step which keeps failing still
fails the test. The blueprints keep the default retry distance in their tests. A shorter one
would let a step fail several times within the deadline, and the test would not see it. Only
a blueprint whose aspect is a receiver which is away sets a shorter distance, and says so in
its test configuration. `Simulator` waits as long as `TIMEOUT`.

On Quarkus, both test classes also check that a test runs on the BPMS of the Maven build. A
Quarkus test does not take its classpath from Maven. It reads the POM again and builds the
application on its own, and the test JVM has other system properties than Maven. So a profile
which switches itself on can be active in Maven and inactive in the test. Then the test runs on
the default BPMS, which the build does not have. The blueprint POM hands the BPMS profile of
the build to the tests as `quarkus.config.profile.parent`. The check compares it with the
BPMS adapters the test loads. It finds them by their Quarkus capability
`io.vanillabp.adapter.<bpms>`. A test started by the IDE has no BPMS profile, so the check
skips there. `bin/check_default_profiles.py` forbids the kind of profile which caused this.
The check also catches every other cause.

They are copies and not a shared module. A blueprint has to build on its own after the split.
And an agent has to be able to read the code which checks its work.

```bash
python3 bin/sync_harness.py            # copy the reference over every existing copy
python3 bin/sync_harness.py --check    # what CI does
```

**Never edit a copy.** Change the reference and run the sync. The script only refreshes copies
which already exist. Putting the first one into a new blueprint is part of creating it. A
blueprint takes only the files it needs (`Simulator.java` only if it has a surrounding system
to simulate).

`SuppressOutputExtension` is for a blueprint whose tests make the application print what does
not belong into a green build log, for example the stack trace of a surrounding system which a
test makes fail on purpose. It collects the output instead of lowering a log level, and shows it
with a test which fails. A log level would drop the lines, and a red test would then say
nothing. Register it before every other extension which prints, so that their lines are part of
what a failing test shows. The Quarkus copy does one thing more: Quarkus logs through JBoss
LogManager, whose console handler keeps the `System.out` it found at the start. So the copy
points every stream handler of that log manager at the current `System.out`.

Everything else in a blueprint's tests is specific to it, and nothing compares it. The
integration test *is* the proof of the aspect, and it is supposed to differ.

## The platform twins

A blueprint exists once per platform, and the two should say the same thing. The platform is
what differs between them: its bean and injection annotations, its HTTP annotations, how
configuration is bound, how a repository looks. The application must not differ: the BPMN
wiring, the business methods, what the test asserts.

There is one exception, and the platform decides it, not the calendar. A blueprint whose
subject a platform does not know cannot exist there. Then it exists once. The index says so
with `status: not-applicable` and a one-sentence reason. The organisation page shows the reason
where the other platform shows its link. A blueprint nobody has ported yet is a different
thing, and it stays `planned`. That gap closes, this one does not. `persistence-active-record`
is the first of this kind: the idiom exists on one platform only.

`bin/check_twin_diff.py` keeps both honest. A blueprint with a single directory fails, unless
the index declares the missing platform not applicable. So leaving a twin out is a decision
somebody writes down, not something a check quietly skips. Pass the index to have that checked.
Without it, a single directory is only reported.

A new family of blueprints may start on one platform. Its twins then come in a phase of their
own, as the Quarkus twins of the first families did. `CATEGORIES_BEFORE_THEIR_TWIN_PHASE` in the
script names such a category. There a twin may be missing while the index says `planned` for it.
Take the category out of the list when its twin phase starts. The list is empty today. `cockpit`
was the last such category, and its Quarkus twins are written.

A single blueprint may also start on one platform, when it comes after the twin phase of its
category. `BLUEPRINTS_BEFORE_THEIR_TWIN_PHASE` names it. The rule is the same: the index says
`planned` for the missing twin, and the blueprint leaves the list when its twin is written. The
list is empty today. `module-process-driver` was the first such blueprint, and its Quarkus twin
is written.

A twin may hold a Maven module of the other platform, when that module is not part of the
application. The simulator of `module-simulator` is the first case, and `module-process-driver`
takes it over. It extends the dev shell simulator of the Business Cockpit, which exists for
Spring Boot only. So the Quarkus twin carries the same simulator, a Spring Boot application with the parent of Spring Boot, and
starts it as a runnable JAR. The application and the tests talk to it over HTTP. Its Java
sources are the same in both twins, so `check_twin_diff.py` finds no difference there. The
README of the Quarkus twin calls it "an application of its own" and does not name the platform,
like every Quarkus README.

Where both twins are there, it compares everything below their `src` directories:

- Java sources, after removing package lines, imports and comments. So a different import or a
  Javadoc written for one platform is never a difference.
- yaml files by their settings, without the comments. Settings only one platform reads, like
  `spring.*` and `quarkus.*`, are left out. `PLATFORM_SETTINGS` in the script lists them. What
  VanillaBP, the adapters and the blueprint read has to be the same.
- every other file byte by byte: BPMN models, templates, SQL scripts, OpenAPI files.

POMs, READMEs and `AGENTS.md` are not compared, because they describe one platform each. Everything
left over has to be approved in
`<group>/<blueprint-id>/twin-diff-allow.txt`, one line per file:

```
<hash>  <kind>  <path>  # why the twins differ here
```

```bash
python3 bin/check_twin_diff.py blueprints.yaml   # what CI does
python3 bin/check_twin_diff.py --update          # write the entries, keeping the reasons given
```

The hash covers the difference, not the file. If you change both twins the same way, it stays.
So ordinary work does not touch this file. If you change one twin alone, the hash changes and
asks for the approval again. That is the whole point. Either a difference comes from the
platform, and then it has a reason written down. Or it is a mistake, which would otherwise
spread to every blueprint copied from this one.

Write the reason in terms of the platform, not of the code. "bean and injection annotations
only" says what a reviewer needs. "uses @Inject" does not.

## The quoted yaml blocks

A README may quote a part of a configuration file. Name the file in backticks in the paragraph right
above the block. `bin/check_yaml_blocks.py` then compares the two: every key of the block has to be in
the file with the same value. The block may leave out what it wants, and it may start at a deeper key.

```bash
python3 bin/check_yaml_blocks.py
```

A block whose paragraph names no file is an example, and the script only lists it. In a file table,
say what a profile file is for and do not list its settings. A list goes stale, and no check reads it.

## The file tables

People read a blueprint through its tables: the core files and the boilerplate files in
`AGENTS.md`, the delta to the base blueprint and "How it works" in `README.md`. A reader looks
at them first, and they go out of date first, because moving a file does not touch them. Story
683 corrected 22 blueprints which still named a profile file which had moved a month earlier.

`bin/check_table_paths.py` reads every table whose first column is `File`. It checks each path
in a row against the file system:

```bash
python3 bin/check_table_paths.py
```

A path may start at the root of the blueprint (`loan-approval/pom.xml`). It may use `...` for
the part the writer left out, or `<...>` for a name the reader chooses. A README names a file
the way its section reads it, `Workflow.java` and not the whole path. So a path which leads
nowhere from the root is looked for below it.

A first cell which is not a file needs no exception of its own, because the header of the table
decides. A table of beans, of BPMN element ids or of placeholders is headed `Bean`, `Name` or
`Placeholder`, and the script does not read it. A row which says the file is `deleted` or
`gone` is read the other way round. It fails when the blueprint still has the file.

### The delta table is complete

A blueprint repository is a complete application. So the table "Delta to the base blueprint"
is the only place which says what differs from the base. An agent which copies only what the
table names misses every file it leaves out. `bin/check_delta_tables.py` diffs each blueprint
with a `base` in the index against that base on the same platform. Every file which is new,
gone or different has to be named in the table:

```bash
python3 bin/check_delta_tables.py blueprints.yaml
```

A file counts as different when its code differs. The id of the blueprint, the name of its H2
database, comments, whitespace and the `name` and `description` of a POM do not count. A row
may name several files: `Service.java` names every file of that name, `model/` every file
below such a directory, and `.../loanapproval/*.java` every file the pattern matches. A file
below `openapi/` is named with that directory, because the OpenAPI file and the configuration
of a module have the same name. The README files, `AGENTS.md` and the pictures differ in every
blueprint and are not compared. The script says why, in its list `ALLOWED`.

## The picture of the process

Every blueprint README shows its process in the first section, before a word is said about it.
Nobody reads a BPMN file, and the model usually shows what a blueprint is about.

The pictures are rendered from the BPMN files and committed. So a README renders on GitHub
without any tooling. `bpmn-to-image` draws them with bpmn-js, the same viewer a user interface
uses to show a diagram:

```bash
npm install -g bpmn-to-image     # once
bin/render_bpmn_images.sh
```

The result goes to `<group>/<blueprint-id>/<platform>/docs/<process-id>.png`, and the README
links it with a relative path (`docs/loan_approval.png`). That keeps working after the split.
Run the script again whenever a model changes, and commit what it wrote.

One picture covers every BPMS. The BPMN files below `processes/<adapter-id>/` differ only in
attributes for the engine, never in the diagram. So the script renders the models of the first
adapter directory it finds. PNG and not SVG, because bpmn-js draws dark strokes on no
background at all. An SVG of that cannot be read in GitHub's dark mode.

## Adding a blueprint

1. Create `<group>/<blueprint-id>/<platform>/` and add it to `<modules>` of the root POM. The
   group is the blueprint's category: `blueprints-modules`, `blueprints-persistence`,
   `blueprints-bpmn`, `blueprints-cockpit` or `showcases`. `bin/check_index_consistency.py`
   rejects a blueprint in the wrong one. A `cockpit-*` blueprint with a user interface comes
   in parts, and each part is a blueprint ID of its own, such as `cockpit-user-task-backend`.
   The tools find a part like any other blueprint, because they read the directories.
2. Copy the structure of `blueprints-modules/module-single/<platform>/` and apply your delta.
   Include the test harness files it needs (see above), and the three files every split
   repository needs of its own:

   ```bash
   cp LICENSE NOTICE .gitignore <group>/<blueprint-id>/<platform>/
   ```

   A blueprint which runs on Camunda 7 runs on Operaton and CIB seven as well, two forks of
   Camunda 7. The script below adds the `operaton` or the `cibseven` profile next to every
   `camunda7` profile, the profile files and the copies of the BPMN files. It names what it left
   for you to do by hand:

   ```bash
   python3 bin/add_bpms_profile.py operaton <group>/<blueprint-id>/<platform>
   python3 bin/add_bpms_profile.py cibseven <group>/<blueprint-id>/<platform>
   ```
3. Write `README.md` (for humans) and `AGENTS.md` (for agents) from the templates. Render the
   picture of the process which the README shows (see above):

   ```bash
   bin/render_bpmn_images.sh
   ```
4. Add the entry to `blueprints.yaml` of the `.github` repository. CI switches
   `platforms.<platform>.status` to `available` once the blueprint has been split out. For a
   platform the blueprint cannot exist for, write the status by hand instead: `not-applicable`
   plus a one-sentence `reason` (see above). No job derives that.
5. Run `./mvnw install verify` for every BPMS profile the blueprint declares. A BPMS which runs
   inside the application needs nothing else. One which runs as a server needs that server.
   `bin/camunda8_cluster.sh start` gives you one (see below), so it is not part of the default
   build.

The index and this repository have to agree. Every blueprint directory is a module of the root
POM and has an index entry. No index entry claims a blueprint which is not here. CI checks that
on every push. To check it locally:

```bash
curl -fsSLO https://raw.githubusercontent.com/vanillabp-blueprints/.github/main/blueprints.yaml
python3 bin/check_index_consistency.py blueprints.yaml
```

An agent picks blueprints by matching the BPMN it has to implement against `covers.bpmn`. So
each kind of event a blueprint's BPMN uses has to be there: `bpmn:BoundaryEvent`, the boundary
event with its definition, as in `bpmn:BoundaryEvent/bpmn:ErrorEventDefinition`, and every
`bpmn:<X>EventDefinition`. Other elements are not required, because nearly every process has
them. The BPMN files of the tests are left out:

```bash
python3 bin/check_bpmn_covers.py blueprints.yaml
```

## Delivery: how a blueprint reaches its own repository

A push to `main` runs `.github/workflows/split.yaml`, which calls `bin/split_blueprints.sh`.
For every directory `<group>/<blueprint-id>/<platform>/` which exists, it

1. creates `vanillabp-blueprints/<blueprint-id>-<platform>` unless it is already there, and
   sets its description and homepage from `blueprints.yaml`,
2. runs `git subtree split` and force-pushes the result onto the mirror's `main`,
3. sets `platforms.<platform>.status` in the index to `available`.

The mirror gets the directory and nothing else. So everything a repository needs has to be
inside it. `LICENSE`, `NOTICE` and `.gitignore` are copies of the ones at the root.
`bin/check_docs_structure.py` fails the build when a blueprint is missing one, or when its copy
differs.

The job is **driven by directories**. Nothing is created in advance. A blueprint appears in the
catalogue as `available` when, and only when, its directory exists and has been pushed out. So
the index can never advertise a repository which is not there. The next run picks up a platform
which arrives later, and nobody has to remember it.

Force-pushing is safe, because a mirror never has commits of its own. It is derived from this
repository. That is also why the mirrors are read-only, and why every blueprint README says
where issues belong. The documentation check makes sure that link is there.

To see what a run would do, without creating or pushing anything:

```bash
DRY_RUN=1 bin/split_blueprints.sh
```

The job needs the repository secret `BLUEPRINTS_SPLIT_TOKEN`, a fine-grained token for the
organisation with `Administration: read and write` and `Contents: read and write`. The
`GITHUB_TOKEN` of the workflow does not work. It is limited to this repository, so it can
neither create the mirrors nor push into them.

## Versions

Blueprints target the versions below. Every blueprint POM repeats them, so this table is the
place to look up what is current.

The two platforms name a line, not an exact version, because the patch inside the line moves on
its own. A Spring Boot or Quarkus patch merges itself once the build is green. A table which
had to be edited for that would be wrong more often than right. The exact version is in the
POMs. Moving the line itself is a pull request somebody reads, and that pull request carries
the new line into this table.

|                              | Version |
|------------------------------|---------|
| Java                         | 21      |
| Spring Boot                  | 4.2.x   |
| Quarkus                      | 3.40.x  |
| `io.vanillabp:vanillabp-bom` | 2.0.1   |

The blueprints build against the versions their POMs name. Only the nightly build uses others:
the snapshots of `.github/nightly-snapshots.properties`, see `When the night goes red`.

`io.vanillabp:vanillabp-bom` manages the versions of the VanillaBP artifacts. A BPMS adapter is
released on its own and has its own version. So its coordinate is in the BPMS profile of every
blueprint POM, and that adapter documents its version. Neither is repeated here. A second place
to look up a version is a second place to have it wrong.

A blueprint with Business Cockpit artifacts also imports
`io.vanillabp.businesscockpit:business-cockpit-bom`, in its top-level POM. The order is: the
platform BOM (or `spring-boot-starter-parent` as the parent), then `vanillabp-bom`, then
`business-cockpit-bom`. The cockpit BOM imports a VanillaBP BOM of its own. It comes last, so the
VanillaBP version of the blueprint wins. The modules name no version of an artifact the cockpit
BOM manages. The cockpit adapters of the BPMS are not in that BOM, so they keep their version
properties, like the BPMS adapters.

An adapter may carry a compatibility value inside its version. Where it does, the engine the CI
starts has to move with it. Renovate cannot cross that boundary on its own. `renovate.json`
extends the preset which that adapter ships, because that preset reads the value. The adapter
which carries the value documents what it means, for Camunda 8 under
[release lines](https://github.com/vanillabp/camunda8-adapter#release-lines).

`bin/camunda8_cluster.sh` has no version of its own. It reads the adapter version from the
blueprint POMs, fetches the POM of that adapter and starts the Camunda version which that POM
names for `io.camunda:camunda-client-java`. This client is the lowest cluster version the adapter
accepts. So the cluster moves with the adapter. A pin used to be here, and it fell behind: it
said 8.10.0 while the adapter was built against 8.10.5. Set `CAMUNDA_VERSION` to run another
version on purpose.

The cluster is one container. It keeps its secondary storage, the place it answers searches from, in
an H2 database in its own memory. No blueprint needs Elasticsearch, the ones which search and which
read history and diagrams included.

Locally the script first asks Maven with your own settings, so an adapter you installed yourself
wins. If that does not find the adapter, it asks again with `.github/maven/settings.xml`. So you need no profile and no settings of your
own to start the cluster. If both fail, the script says what Maven reported and what you can do.

### What the platform manages gets no version in a blueprint

Spring Boot and Quarkus each publish a BOM (bill of materials) with the versions of the
libraries they bring. A Spring Boot twin gets it through `spring-boot-starter-parent`, or
imports the Spring Boot BOM where a module cannot have that parent. A Quarkus twin imports the
Quarkus BOM. The BOM answers a question nobody here should have to ask: does this version of a
library fit the Spring Boot or Quarkus version in use? The platform has already answered it.

A library which the BOM of the twin's platform manages, or which a Spring Boot starter or a
Quarkus extension brings along, gets no version property and no pin in the blueprint POM.
Renovate raises the parent or the BOM, and the library moves with it.

Each twin takes the versions of its own platform. A Spring Boot twin never imports the Quarkus
BOM, and a Quarkus twin never imports the Spring Boot BOM. Where both are imported, the first
import wins for every library the two have in common, and the other platform gets a version it
was not built for. This happened in a framework repository with H2: the Spring Boot BOM was
imported first, so the Quarkus half got H2 2.4, but Quarkus 3.40.2 needs 2.5.

A pin of our own is an exception. There are three reasons for one: the BOM does not manage the
library, a security fix is needed before the BOM has it, or the BOM brings a broken version. A
comment stands right at the pin. It gives the reason and says what has to happen before the pin
can go, for example "until the Quarkus BOM manages AssertJ". Whoever takes a Spring Boot or
Quarkus update reads these comments, and removes in that same update every pin whose condition
is now met. The comment is the same in every blueprint POM which carries the pin, so one search
finds all copies. A pin without such a comment names a library which no BOM brings. It is still
checked at every Spring Boot or Quarkus update, because a BOM may have taken the library on since.

The two twins may build with different versions of the same library, because Quarkus already
wants a newer one while Spring Boot still wants the older one, or the other way round. That is
fine: an application runs on one platform only, and each twin builds and tests with the version
of its platform. A blueprint has no module which both twins share (rule 1). If one ever gets
one, that module sets no version of its own, compiles against the older of the two versions and
uses only API which both have. The tests of each twin prove that it works with that platform's
version. If the APIs drift apart, the part which differs moves into the twins.

## What CI builds

There are five workflows, and they answer five different questions.

|        Workflow         |                                            Question                                             |
|-------------------------|-------------------------------------------------------------------------------------------------|
| `checks.yaml`           | do index, documentation, file tables, harness copies, platform twins and BPMS profiles agree?   |
| `build.yaml`            | does every blueprint build and test, alone and through the aggregator, on every BPMS it claims? |
| `nightly.yaml`          | does it still against the snapshots of VanillaBP, the adapters and the cockpit of today?        |
| `nightly-issue.yaml`    | does anybody hear about it when the night says no?                                              |
| `main-build-issue.yaml` | does anybody hear about it when a push to `main` says no?                                       |

The job which matters most is `blueprint`. It builds `<group>/<blueprint-id>/<platform>/` with
a plain `mvn`, without the aggregator, the wrapper or the root POM. That is exactly the
repository a user clones after the split. So a blueprint does not need to be split to find out
whether it works. Nobody maintains the matrix. It is the list of directories which exist, the
same rule the split job follows, crossed with the `bpms` list of each blueprint in the index
(`bin/build_matrix.py`). A blueprint which cannot run on an engine says so once, in its index
entry, next to everything else it declares. A directory which the index does not know yet is
built against every engine. Being unknown is a finding of its own, not a reason to test less.

The list is cut into three parts, and the jobs `blueprint-1`, `blueprint-2` and `blueprint-3`
build one part each, one after the other. GitHub starts no more than 256 jobs from one matrix,
and a full run with four engines has more. `nightly.yaml` does the same with `freshness-1` to
`freshness-3`.

A cockpit blueprint with a user interface is the one exception to "alone". Its backend builds
alone, and `build.yaml` builds it like any other blueprint. Its frontend is an npm project, and
`frontend.yaml` builds it. Its application and its bundle take the workflow module of the
backend and the UI jar of a frontend, and nothing publishes those from this repository. So
`build.yaml` leaves them out, the aggregator included. `cockpit-applications.yaml` builds the
parts one after the other: the backend, every frontend, and then each application and bundle
once per frontend, with exactly that one UI jar in its local repository. The application which
takes its user interface from nginx has a workflow of its own, `cockpit-application-proxy.yaml`.
`bin/build_matrix.py` decides which directories these are, from the directories which exist:
every part of a cockpit blueprint other than its backend.

A BPMS which runs inside the application needs nothing. One which runs as a server has to be
started first. `bin/camunda8_cluster.sh` starts the one this repository builds against:

```bash
bin/camunda8_cluster.sh start
cd blueprints-bpmn/bpmn-service-task/springboot
mvn -s ../../../.github/maven/settings.xml -Pcamunda8 clean install verify
bin/camunda8_cluster.sh stop
```

The blueprints name releases, so `-s` is not needed to find them. It names the settings CI builds
with. To build against snapshots, add `-Pvanillabp-snapshots`, see `Reading the VanillaBP
snapshots`.

`clean` matters when you switch the profile in a tree you have already built. The output of the
previous profile stays in `target/`. The build then runs against the adapter of that profile,
while the command line names the other one. VanillaBP reports it correctly. But the message is
about a missing address, or about an environment variable for an unknown adapter. It takes a
while to connect that to a directory nobody cleaned. CI never sees this, because it starts from
a fresh checkout.

The address reaches the blueprint as an environment variable which binds to
`vanillabp.adapters.camunda8.rest-address`. Both spellings of the name are set, because the two
platforms read the dash in a key differently. That is the framework's rule, not this
repository's. The wiki writes it out for
[Spring Boot](https://github.com/vanillabp/adapter-platform-integration/wiki/Spring-Boot-integration#overriding-configuration-via-environment-variables)
and for
[Quarkus](https://github.com/vanillabp/adapter-platform-integration/wiki/Quarkus-integration#overriding-configuration-via-environment-variables).
No CI-specific address is checked in anywhere.

### What a pull request builds, and what only the night builds

A full run on all four engines has more than 300 jobs and takes about an hour. Camunda 7 alone
has about 80. So the engines are split by event:

|             Event              |                                       Engines                                       |
|--------------------------------|-------------------------------------------------------------------------------------|
| pull request                   | Camunda 7. A blueprint which does not run on it builds on the first engine it names |
| push to `main`                 | every engine of each blueprint the change touches                                   |
| nightly build (`nightly.yaml`) | every engine of every blueprint                                                     |
| cockpit applications at night  | every engine, `cockpit-applications.yaml` and `cockpit-application-proxy.yaml`      |

The jobs without an engine, `checks.yaml`, `frontend.yaml` and the aggregator `monorepo`, run on
every pull request as before. `bin/build_matrix.py --engine camunda7` is what narrows the list.
A pull request which is green on Camunda 7 can still break another engine. The push to `main`
or the next night shows it, and both open the issue described under
`When the night goes red`.

The applications and bundles of the cockpit blueprints are not part of `nightly.yaml`, because
`build.yaml` leaves them out. Their two workflows have a schedule of their own, half an hour
after the nightly build. A red night of these two shows in the list of workflow runs, not in the
nightly issue.

### Reading the VanillaBP snapshots

`spi-for-java`, the platform, the BPMS adapters and the Business Cockpit publish their
snapshots to the snapshot repository of Maven Central, which needs no login.
`.github/maven/settings.xml` names it in the profile `vanillabp-snapshots`, and the same file
works locally. The blueprint POMs stay free of all this. A blueprint shows what an application
needs, and that is Maven Central.

The blueprint POMs name releases, so the settings file does not turn that profile on. Every
build reads Maven Central only, except the nightly build. It names the profile on the command
line, with `-Pvanillabp-snapshots`.

Two JARs come from another place. Maven Central does not have the runnable JARs of the Business
Cockpit and of its dev shell simulator, so the cockpit blueprints download them from the
[GitHub release of the cockpit](https://github.com/vanillabp/business-cockpit/releases). The
version in `dev-shell-simulator.version` has to be a release for that reason, and the nightly
does not change it.

### Which platform a run built against

A snapshot of the framework keeps its version until the next release, and the framework
publishes under that version several times a day. So the version in a build log does not say which framework a run used. Two
runs of the same branch can mean different things.

`bin/platform_snapshot.sh` writes it down. `build.yaml` calls it in the aggregator job and in
every blueprint job. Each run then has a list like this in its summary:

```
- `io.vanillabp:vanillabp-bom` 2.0.0-20260926.082311-263
- `io.vanillabp:vanillabp-schema` 2.0.0-20260926.082311-203
```

The timestamp and the number after it name the build which the snapshot repository served. So
you can read two runs next to each other. The BPMS adapters of a run are in the list as well,
because they come from the same repository. The script only names what Maven fetched during the
run. If Maven refreshed nothing, the report says so. It does not pass off the runner's cache as
the framework of today.

Read it before you conclude anything from a green job next to a red one. On the 25th of
September 2026 seven blueprint jobs were green and one was red, and they looked comparable.
They were not. The green ones ran at 13:46. The framework published a new table at 14:39. The
red one was a second attempt of the same run, started the next morning. A re-run of the failed
jobs does not run the aggregator again. That is why every blueprint job reports for itself.

### When the night goes red

A pull request build sees what changes in this repository. The framework lives in other
repositories and is published again several times a day. So a pull request build cannot see a
platform change which breaks a blueprint. It has happened. A change in the Spring Boot
integration left two blueprints unable to compile, every pull request stayed green, and a
person found it a day later.

`nightly.yaml`, the `Nightly SNAPSHOTs build` of the README, builds every blueprint on every
BPMS against the snapshots which VanillaBP, the BPMS adapters and the Business Cockpit publish
from their main branches today. It does not take the versions of the blueprint POMs. It takes
them from `.github/nightly-snapshots.properties`, one line `property=version` per POM property,
and `bin/nightly_snapshots.py --apply` writes them into the blueprint POMs of its own checkout
before anything is resolved. Nothing of that is committed. The npm module kit is not in that
file: the frontends take its releases, and Renovate proposes them.

So a red night is a signal for the next release. That release breaks a blueprint, or it needs a
change in one. It is no alarm for somebody who copies a blueprint today, because the blueprints
build against what their POMs name, and `build.yaml` checks that on every pull request.

The POM files are rewritten, not overridden with `-D` on the command line, because a Quarkus
test resolves the deployment artifacts of its extensions with a resolver of its own, and that
resolver reads the POMs again. `checks.yaml` runs `bin/nightly_snapshots.py --check` on every
pull request. It fails when a property of the file is in no POM, when a version there is no
snapshot, or when a line is still on the snapshot of a version the POMs already name as a
release.

`quarkus.version` may stand in that file as a release. When VanillaBP moves to a new major version
of Quarkus, its snapshots need that version, but the blueprints keep the old one until the release
of VanillaBP is out. So the night shows early what the blueprints need for the move. The line goes
in the pull request which moves the POMs, and `--check` asks for that.

The workflow asks to run at 02:07 UTC. It only asks, because GitHub puts a scheduled run into a queue instead
of starting it. The odd minute is because that queue is longest on the hour. The run also comes
after the four platform repositories which measure the same published snapshot, the last of them
at 01:11.

It starts with the job `platform`. That job writes down which platform build the night got and
which versions the file gave it. The jobs restore the Maven cache of `main`, but they delete
every snapshot in it first, and every job resolves its snapshots with `--update-snapshots`. So
nothing here can quietly build against yesterday's framework.

Every job which builds a blueprint, an application or a bundle resolves its snapshots in a step
of its own, with `bin/resolve_snapshots_at_once.sh`, and then builds with
`--no-snapshot-updates`. A build with tests runs for up to twenty minutes, and a publish of the
framework takes about ten. With
`--update-snapshots` in the build itself, Maven asks for each snapshot only when a module first
needs it. A build during a publish can then get one artifact from before the publish and another
one from after it, and fail without any change here. Resolving everything first takes a minute
or two, so that window is much smaller. `bin/platform_snapshot.sh` writes down in the summary of
each job which snapshot builds it took.

Every job which went red attaches its surefire and failsafe reports to the run. The artifact is
called `test-reports-<blueprint>-<bpms>`, with the slashes of the blueprint path turned into
dashes. GitHub keeps it for thirty days, longer than the log of the job. The issue below spells
out the name of the first red job. So the failed test is one download away, and you do not have
to scroll through a log which is thrown away sooner.

A red job of this workflow or of `build.yaml` also attaches the logs of the simulators the tests
started: `target/dev-shell-simulator.log` of the dev-shell simulator in the cockpit blueprints,
and `target/simulator.log` of the simulator applications in `module-simulator` and
`module-under-load`. The simulators write to these files and not to the console, so without the
upload they are gone with the runner. The artifact is called
`simulator-logs-<blueprint>-<bpms>-attempt-<n>`, because a re-run of a failed job uploads into
the same run again. GitHub keeps it for seven days. A blueprint which starts no simulator
uploads nothing.

A red night becomes a GitHub issue under the label `nightly`, written by `nightly-issue.yaml`.
There is one issue for the whole night. The first thing in it is the count of the blueprints
which broke. Many at once means the platform, one alone means that blueprint. While the issue
is open, every further red night is a comment on it, and so is the first night which is green
again. Whoever fixes the break closes the issue. Nothing in this repository closes it.

A red build of `main` after a push gets the same kind of issue, under the label `main-build`,
written by `main-build-issue.yaml`. It listens to `Build`, `Checks` and the three cockpit
workflows. A pull request builds Camunda 7 only, so this is where a break on another engine
shows first. Every text in both issues says what started the build, the night or a push. A red
push with a green night means the push broke it: revert the merge or fix it forward. Red in
both means a version moved: update it. A red night and a red push within 24 hours go into one
issue, whichever came first. vanillabp/ops closes an issue once the newest run of the workflow
which its newest text links to is green.

This is the same build by hand. Run it when the issue names a blueprint. The issue also names
the BPMS, and that is the profile to pass. The first line rewrites the POMs of your working
tree, and the last one takes that back, together with any other change to a POM. So start from
a clean tree:

```bash
bin/nightly_snapshots.py --apply
cd <group>/<blueprint-id>/<platform>
mvn -s "$PWD/../../../.github/maven/settings.xml" \
  --update-snapshots -Pvanillabp-snapshots -P<bpms> verify
cd - && git checkout -- '*pom.xml'
```

### After a release

`.github/nightly-snapshots.properties` is the one place to change for the nightly. When a
repository of the framework releases, its line there moves to the next snapshot that repository
builds on `main`, for example from `2.0.1-SNAPSHOT` to `2.0.2-SNAPSHOT` once 2.0.1 is out. The
blueprint POMs move to the release in the same pull request, and `checks.yaml` makes sure that
the two do not end up the wrong way round.

Nothing else changes. `.github/maven/settings.xml` turns no snapshot profile on by itself, and
only `nightly.yaml` sets `VBP_SNAPSHOTS_FROM`. That variable turns on the profile for GitHub
Packages, so a workflow which sets it reads snapshots from there. Keep it out of every other
workflow. If the blueprint POMs ever name snapshots again before a release, as they did before
2.0.1, the Maven calls of `build.yaml`, `cockpit-applications.yaml` and
`cockpit-application-proxy.yaml` need `-Pvanillabp-snapshots` until then. Take it out again in
the pull request which moves the POMs to the release.

## Dependency updates

Renovate opens the pull requests (`renovate.json`) at night. A patch merges itself once the
checks above are green, and so does a minor of a workflow action, a build tool or a test
library. Every other minor and every major waits until somebody has read its release notes:
the worker of [vanillabp/ops](https://github.com/vanillabp/ops/blob/main/OPERATIONS.md) or a
person. These are the rules of all VanillaBP repositories.

Every blueprint POM repeats the same versions. So an upgrade is one pull request which touches
all of them, never one per blueprint. Only one is open at a time, so the matrix does not compete
with the branch somebody works on. A pull request which waits therefore holds back the ones
after it.

Two exceptions are on purpose:

- VanillaBP and the BPMS adapters are left out. Their versions follow the framework and are
  raised when a release is cut, together with their lines in
  `.github/nightly-snapshots.properties` (see `After a release`). Once an adapter which pins its
  engine is released, the preset it ships keeps an update inside the line the blueprints build
  against.
- A minor of Spring Boot or Quarkus gets a pull request of its own. The line is also written in
  the table under `Versions` above, and a bot cannot carry it there.

Automatic merging relies on the checks being required for the branch. Without branch protection
which names them, Renovate merges as soon as GitHub lets it. Nobody wants that.

Require the job `verified`, not the matrix jobs. The matrix is generated from the directories
which exist, so its job names change with every blueprint added. A required check which nobody
produces any more blocks every pull request. `verified` waits for all of them and keeps its
name.

## Writing style

The rule for how we write is in [`AGENTS.md`](./AGENTS.md), under `How we write`, in the form an
agent reads. It holds for every English text here: the READMEs and `AGENTS.md` files of the
blueprints, this file, the Javadoc and the comments which explain something, in the main code
and in the tests, log messages, and the texts of commits and pull requests. In short:

Most people who read a blueprint read English as a second language, and so does the
maintainer. Long sentences, rare words and stacked nouns slow them down. Write so that
nobody has to read a sentence twice.

Short main sentences, one thought each. One subordinate clause is enough. Active voice.
The common word instead of the rare one: `use` instead of `leverage`, `about` instead of
`regarding`, `so` instead of `consequently`, `has` instead of `possesses`. A technical term
stays a technical term, but say what it means the first time it turns up, and write an
abbreviation out once. If a sentence trips you up when you read it aloud, rewrite it.

People read blueprints more often than they run them, so the prose matters as much as the
code. Write plainly: no em dashes, no bullet lists whose items start with a bolded label, no
groups of three for the sake of rhythm, no phrases about how important something is. Say what
a thing is, not what it "serves as". Drop hedging and filler.

Nothing a program reads is renamed for the sake of language. Class and method names,
configuration keys and artifact coordinates stay as they are, because the tests and the
other repositories point at them.

### What a blueprint may point at

A blueprint explains how the framework behaves by linking the
[wiki](https://github.com/vanillabp/adapter-platform-integration/wiki). The wiki is the
documentation of that behaviour for users, and it is corrected when the behaviour changes.
Nothing here cites a framework story number, an issue or a pull request. Those record a
conversation at a point in time, and the reader of a blueprint cannot reach them. So a citation
into one is a dead end, and nothing in any build notices it.

Where the wiki does not say it, the blueprint says it in its own words, completely enough to
stand on its own. The missing sentence becomes a change to the wiki. A blueprint may run into
something the framework does not cover at all. That is a finding for the framework. It goes
into the framework's roadmap as a story, not into a register here. This repository had such a
register until every one of its entries was closed. Keeping it after that only invited
citations into it.

The framework's own repositories keep a `DECISIONS.md` next to their code. A blueprint does not
cite it either. It belongs to that repository and speaks to whoever changes it. A blueprint
speaks to somebody who writes an application. Link the wiki page of the adapter or the
platform which describes the behaviour instead. Where no page describes it, say in plain words
what happens. A number in another repository can change, and a copied blueprint keeps pointing
at it. `bin/check_foreign_decisions.py` rejects such a number and a link into the
`DECISIONS.md` of another repository:

```bash
python3 bin/check_foreign_decisions.py
```

The SPI is documented in the [wiki of spi-for-java](https://github.com/vanillabp/spi-for-java/wiki),
one page per topic. Link that page, never an anchor of the README of spi-for-java. The README
only lists the wiki pages. `bin/check_spi_readme_links.py` rejects such a link:

```bash
python3 bin/check_spi_readme_links.py
```

## Decisions

This repository keeps no `DECISIONS.md`. A decision is written down where it applies. A rule
which every blueprint follows goes into this file. A choice which belongs to one blueprint goes
into its `README.md` or `AGENTS.md`, where the reader of the blueprint finds it. A log next to
them would say the same thing a second time, and the two would drift apart.

A branch may still bring a file to `DECISIONS.pending/`, one per decision. It makes the decision
easy to see in the review of the branch. The file lives until the next merge. Then the next
change checks that the decision is in one of the files above, adds it there where it is
missing, and deletes the file. Nothing cites such a file, and `DECISIONS.pending/README.md`
says the same for whoever finds the directory.

## Formatting

Spotless runs during `process-sources` and fails the build on violations:

```bash
./mvnw -N spotless:apply
```

The goal runs without recursion (`-N`), because Spotless is declared in the root POM only. A
blueprint's POM shows what a VanillaBP application needs, and none of our build tooling.

The Eclipse JDT formatter configured in `formatting_conventions.xml` formats Java (2-space
indentation, import order `java,javax,org,com,at.phactum`, one line per method call in fluent
APIs of more than one call). POMs are sorted, and Markdown is formatted as well.

Two kinds of YAML are left out, both because the formatter drops comments. The first are GitHub
workflow files, where it also removes the quotes around version numbers and turns `"3.10"` into
`3.1`. The second is everything below a blueprint's `src/`, where the comments are what the
blueprint teaches.

## License

By contributing you agree that your contribution is licensed under the
[Apache License, Version 2.0](LICENSE).
