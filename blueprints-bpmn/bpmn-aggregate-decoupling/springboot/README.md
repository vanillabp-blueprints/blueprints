![Header](./readme/vanillabp-headline.png)

# Decoupling BPMN from the data model

[![Apache License V.2](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)

A deployed process lives longer than the code around it. Instances run on it while the data
model below them still changes. Every attribute the model reads is a promise that the attribute
keeps its name and its meaning. This blueprint keeps that promise small. The BPMN (Business
Process Model and Notation) model asks questions, and the workflow aggregate answers them. Only
the answers are shared with the BPMS (business process management system).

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

## What this blueprint shows

![The loan approval process, deciding on two questions the aggregate answers](docs/loan_approval.png)

A loan approval which rates a request, decides how risky it is, and takes one of three
branches. The risk is an enum called `RiskClass`. Nothing outside the application knows it
exists.

The model asks two questions:

```xml
<bpmn:conditionExpression>${approvableWithoutReview}</bpmn:conditionExpression>
<bpmn:conditionExpression>${worthAManualReview}</bpmn:conditionExpression>
```

The aggregate answers them, from data the model never names:

```java
@SyncWithBPMS
public boolean isApprovableWithoutReview() {
  return riskClass == RiskClass.LOW;
}
```

In the first version of this application, `riskClass` was a boolean called `acceptable`.
Turning it into an enum changed Java and one method. Neither the BPMN nor a single running
workflow noticed. If the condition had read the attribute, the same change would have needed a
new process version, plus migrated data for every instance waiting at the gateway.

The second half of the blueprint is about what leaves the application. The class carries
`@NoSyncWithBPMS`, so nothing is shared by default. The two getters the model needs carry
`@SyncWithBPMS`:

```java
@NoSyncWithBPMS
public class Aggregate {
  private String customerName;   // stays here
  private Integer creditRating;  // stays here
  private RiskClass riskClass;   // stays here
}
```

The BPMS holds the two answers and the id of the workflow aggregate. The id is the one value
the annotations cannot keep out, because VanillaBP needs it to find the workflow again. That is
a good reason to make it a [natural id](https://github.com/vanillabp/spi-for-java/wiki/The-workflow-aggregate#natural-ids)
of the business case. This application uses the id of the loan request. So a workflow started
twice for the same request is a duplicate you can detect, not a second case.

Everything else stays where it was written. The customer's name is personal data, and no
process needs it. The rating is an intermediate result. The risk class belongs to the
vocabulary of the application, not of the model. Sharing them would mean keeping them in two
places, and one day explaining why a name is in a BPMS backup.

The conditions are answered at the same time and have to mean the same thing on every engine.
So they must not overlap. `isApprovableWithoutReview` and `isWorthAManualReview` are derived
from one value and cannot both be true. Two conditions which can be true at once leave the
choice to the engine, and engines decide that differently. The last branch is the default flow.
It is taken when the answer to both questions is no.

## Delta to the base blueprint

Compared to [`module-single`](https://github.com/vanillabp-blueprints/module-single-springboot):

|                               File                               |                                          What is different                                          |
|------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------|
| `loan_approval.bpmn`                                             | an exclusive gateway with a default flow, its conditions naming two getters and no attribute        |
| `Aggregate.java`                                                 | `@NoSyncWithBPMS` on the class, `@SyncWithBPMS` on the two getters, and the data behind the answers |
| `RiskClass.java`                                                 | the enum the model knows nothing about                                                              |
| `Service.java`                                                   | derives the risk class from the rating and the configured thresholds, and one method per branch     |
| `WorkflowTaskHandler.java`                                       | a `@WorkflowTask` method per branch                                                                 |
| `ApiController.java`, `loan-approval/openapi/loan-approval.yaml` | the start URL takes the name of the customer as well                                                |
| `loan-approval.yaml`, `LoanApprovalProperties.java`              | the two thresholds the risk class is derived from                                                   |
| `LoanApprovalIT.java`                                            | one test per risk class, plus one showing that the process runs without the customer's name         |

[`bpmn-gateways`](https://github.com/vanillabp-blueprints/bpmn-gateways-springboot) shows how a
gateway is modelled and what a condition may read. This blueprint takes that as given. It is
about what the model asks for and what the BPMS gets to see.

## Running it

Requires a JDK 21 or newer. Camunda 7 is embedded, so nothing else has to run:

```bash
mvn install verify
```

To run it on another BPMS, pick another Maven profile. Not one line of Java changes:

```bash
mvn install verify -Pcamunda8
```

Camunda 8 is a remote engine, so a cluster has to run. Start one. Its address and everything
else specific to that engine are in its profile file
`application/src/main/resources/application-camunda8.yaml`. The module's own test has a copy:

```yaml
vanillabp:
  adapters:
    camunda8:
      # Camunda 8 is a remote engine: point this at your cluster.
      rest-address: http://localhost:8080
      # With a lease, the cluster takes the answer of the current activation only. The key
      # has no default. The 8.8 and 8.9 lines accept it and do nothing. On an 8.10 cluster
      # older than 8.10.10, a leased job can wait a whole job-timeout for nobody, and the
      # adapter warns at startup. Choose 'do-not-use' there. The cluster never takes a
      # lease off a job again. The wiki says why:
      # https://github.com/vanillabp/camunda8-adapter/wiki/Configuration#a-job-somebody-else-holds
      job-lease: use
```

The blueprint leases its jobs. With a lease, the cluster takes the answer of the current
activation only, so a run whose lock ran out cannot overwrite what a newer run wrote. On an 8.10
cluster older than 8.10.10, a leased job can wait a whole `job-timeout` for nobody. The adapter
then warns at startup, so choose `do-not-use` there. The cluster never takes a lease off a job
again. The
[wiki of the Camunda 8 adapter](https://github.com/vanillabp/camunda8-adapter/wiki/Configuration#a-job-somebody-else-holds) explains why.

The file is loaded because the Maven profile `camunda8` sets the Spring profile of the same
name. So you choose the engine once, on the Maven command line. The build, the tests and
`spring-boot:run` all follow it.

[Operaton](https://operaton.org), the open source successor of Camunda 7, is embedded as well
and needs nothing else either. The BPMN files are the ones of Camunda 7, because Operaton reads
their `camunda:` attributes:

```bash
mvn install verify -Poperaton
```

[CIB seven](https://cibseven.org), a fork of Camunda 7 made by CIB software, is embedded as
well and needs nothing else either. The BPMN files are the ones of Camunda 7, because CIB seven
reads their `camunda:` attributes:

```bash
mvn install verify -Pcibseven
```

Start the application:

```bash
mvn -pl application spring-boot:run
```

You see nothing about identifiers at startup. The BPMS profiles of this blueprint set
`name-clash-avoidance: use-prefix`. So VanillaBP puts the workflow module ID in front of every
identifier before it reaches the engine, and takes it off again on the way back. The BPMN
files, the business code and the rest of the configuration keep the plain names. No tenant is
involved, which matters on a BPMS licensed per tenant.
[The wiki](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules#how-name-clashes-are-avoided)
explains the modes and what each of them costs.

The amount decides the risk class, and with it the branch. So this is the URL to play with:

```
http://localhost:8080/loan-approval/api/start?amount=5000
```

An amount of 5000 gives a rating of 50. That is at or above the configured low-risk rating of
30:

```
Loan approval '6f80…' started
Loan approval '6f80…' has a rating of 50, which is risk class LOW
Loan approval '6f80…' was approved
```

1500 gives a rating of 15. That is below the low-risk rating and at or above the medium one, so
a person has to look at it:

```
Loan approval 'ae8b…' has a rating of 15, which is risk class MEDIUM
Loan approval 'ae8b…' goes to a manual review
```

300 gives a rating of 3. The answer to both questions is no, so the default flow is taken:

```
Loan approval 'dea6…' has a rating of 3, which is risk class HIGH
Loan approval 'dea6…' was rejected
```

You can pass the customer's name as well. The point is that nothing changes when you do:

```
http://localhost:8080/loan-approval/api/start?amount=5000&customerName=Alex%20Customer
```

It is stored with the aggregate and shown by `http://localhost:8080/loan-approval/api/<id>`. It
never leaves the application.

Both thresholds are in the module's own configuration
(`loan-approval/src/main/resources/loan-approval/loan-approval.yaml`). Move them, and the same
amounts end up in another risk class. Nobody touches the model.

Camunda 7 serves its own web applications, and the `camunda7` profile of this blueprint
configures a user for them. They show which branch an instance took and which variables the
engine holds, which is where the two annotations become visible from outside: the two answers
are there, the customer's name is not. Where they are served and how to log in is in the
[adapter's wiki](https://github.com/vanillabp/camunda7-adapter/wiki/Cockpit-Tasklist-and-Admin).

## How it works

|                                          File                                          |                                            Role                                             |
|----------------------------------------------------------------------------------------|---------------------------------------------------------------------------------------------|
| `loan-approval/src/main/resources/loan-approval/processes/camunda7/loan_approval.bpmn` | the process: one exclusive gateway whose conditions name two getters                        |
| `.../loanapproval/model/Aggregate.java`                                                | the questions, the data behind them, and the two annotations which decide what is shared    |
| `.../loanapproval/model/RiskClass.java`                                                | the data model the BPMN does not know: three values, replaceable without a process version  |
| `.../loanapproval/Service.java`                                                        | derives the risk class from the rating and the thresholds, and does the work of each branch |
| `.../loanapproval/WorkflowTaskHandler.java`                                            | one `@WorkflowTask` method per branch, each of them forwarding to `Service`                 |
| `loan-approval/src/main/resources/loan-approval/loan-approval.yaml`                    | the thresholds, which is where a number like "30" belongs                                   |
| `loan-approval/src/test/.../LoanApprovalIT.java`                                       | one test per risk class, each one steered by the amount alone                               |

The order of events: `Service#assessRisk` writes the rating and the risk class. VanillaBP saves
the aggregate when the task handler returns, and shares what the annotations allow. Then the
BPMS evaluates the conditions of the gateway. It reads the two getters at that moment. So a
question is answered from what the task just computed.

`@SyncWithBPMS` on a getter makes this work on a BPMS which holds its own copy of the data.
Without it, an engine has nothing to evaluate a condition on. The wiki page linked below says
which attributes an adapter shares by default, and what a nested value turns into.

## Documentation

- [Decoupling BPMN from the data model](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates#decoupling-bpmn-from-the-data-model): the pattern this blueprint follows, and what reading an attribute costs instead
- [Sharing workflow-aggregate data](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates#fine-grained-control-over-attributes-synchronized-to-the-bpms): `@SyncWithBPMS`, `@NoSyncWithBPMS`, and what a BPMS gets to see
- [Workflow aggregates](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates): why there are no process variables, and what a condition can read
- [Natural ids](https://github.com/vanillabp/spi-for-java/wiki/The-workflow-aggregate#natural-ids): the one value every BPMS is given, and why a business identifier belongs there
- [Wire up an expression](https://github.com/vanillabp/spi-for-java/wiki/Wiring-an-expression): how an expression in the model reaches your data
- the wiki of the [BPMS adapter](https://github.com/vanillabp/adapter-platform-integration/wiki/BPMS-adapters) you use: the expression language of that engine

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
