![Header](./readme/vanillabp-headline.png)

# Two workflow modules talking to each other

[![Apache License V.2](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)

Two use cases need each other. One asks, the other answers, and both are workflow modules with
a process of their own. The tempting shortcut is to let the two processes exchange messages
directly. This blueprint does not, and the reason is the whole point. BPMN models which know
each other are two halves of one process, deployed as if they were independent.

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

Instead, an interface and an event cross the border, both in a JAR of their own. A delta on top
of [`module-multi`](https://github.com/vanillabp-blueprints/module-multi-springboot). Its
conventions are used here unchanged and not explained again: a module wires itself, bean names
are per module, and identifiers are kept apart in the BPMS (business process management
system).

## What this blueprint shows

![The loan approval process](docs/loan_approval.png)

![The risk assessment process](docs/risk_assessment.png)

A loan approval which cannot decide on its own. It needs the verdict of the risk assessment,
which is a use case of its own with a process of its own. The loan approval asks, goes on with
its own work, and waits at a message event. The risk assessment does what it was asked,
announces the result and is done.

### The border between the two modules

`banking-api` is the whole contract. It holds two files:

```java
public interface RiskAssessments {
  void request(String caseId, int amount);
}

public record RiskAssessed(String caseId, int score) {}
```

- **The request is a method call.** The asking module compiles against the interface, the
  answering module implements it, and neither of them names the other. What the answering
  module does with the request is not part of the contract. It could be a process, a table, or
  a call to a rating agency.
- **The answer is an event.** It has to be. A module which delivered its answer by calling back
  would know its callers, and could no longer be deployed without them. So it announces the
  answer, and whoever waits listens.
- **No BPMN, no aggregate, no `ProcessService` crosses.** The case id does, as a string.
  `module-multi` gives the same list for shared code. Here it is the border itself.

### How the processes learn about it

Neither model knows the other module:

- The loan approval has an ordinary service task *Request risk assessment*. Its handler calls
  the interface. The model does not show that the call leaves the module, and it must not.
- Then it waits at a message event *RiskAssessed*. Which module causes that message is not
  modelled either.
- The risk assessment has a service task *Publish assessment*. That is where its answer leaves
  the module. It is modelled as a task and not hidden in a callback, so the model shows where
  the module speaks.

One class connects the event with the waiting process: `RiskAssessedListener`. It takes the
event and calls the business code, which correlates the message. It is a driving adapter,
exactly like the REST controller next to it. It exists so that the answering module does not
need to know the waiting one.

### What comes from `module-multi` unchanged

Having two workflow modules at all is the subject of that blueprint, so it is not repeated
here. Each module brings an auto-configuration and wires itself. It names its beans
`<workflow-module-id>_<SimpleName>` and keeps its resources below a directory of its own. The
application sets `name-clash-avoidance: use-prefix`, so the two modules cannot collide inside
the engine. The only new thing here is the border between them.

## Delta to the base blueprint

Compared to [`module-single`](https://github.com/vanillabp-blueprints/module-single-springboot).
The rows which say "as in `module-multi`" are what this blueprint shares with
[`module-multi`](https://github.com/vanillabp-blueprints/module-multi-springboot), whose two modules know
nothing of each other:

|                                                           File                                                            |                                                                                                            What is different                                                                                                            |
|---------------------------------------------------------------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `banking-api/.../RiskAssessments.java`                                                                                    | new: the interface one module offers the other, the request half of the contract                                                                                                                                                        |
| `banking-api/.../RiskAssessed.java`                                                                                       | new: the event carrying the answer, because the answering module must not know its callers                                                                                                                                              |
| `banking-api/pom.xml`                                                                                                     | new: the Maven module of the contract, with no aggregate, no BPMN and no process                                                                                                                                                        |
| `banking-api/.../WorkflowModuleBeanNameGenerator.java`                                                                    | new: names the beans of a module `<module-id>_<SimpleName>`, as `banking-commons` does in `module-multi`                                                                                                                                |
| `risk-assessment/`                                                                                                        | the second module now answers the first one: its `Service` implements the interface and publishes the event                                                                                                                             |
| `.../loanapproval/RiskAssessedListener.java`                                                                              | new: where the event enters the asking module and becomes a correlated message                                                                                                                                                          |
| `.../loanapproval/Service.java`                                                                                           | asks the other module through the interface, and takes its answer onto the aggregate                                                                                                                                                    |
| `.../loanapproval/Workflow.java`                                                                                          | correlates the message `RiskAssessed`                                                                                                                                                                                                   |
| `.../loanapproval/WorkflowTaskHandler.java`                                                                               | the method of the service task which asks the other module                                                                                                                                                                              |
| `.../loanapproval/model/Aggregate.java`                                                                                   | `riskScore`, the answer of the other module                                                                                                                                                                                             |
| `.../loanapproval/config/*.java`, `META-INF/spring/...imports`                                                            | as in `module-multi`: the module brings an auto-configuration and the bean names of its module                                                                                                                                          |
| `loan-approval/.../loan_approval.bpmn`                                                                                    | a service task asking, and a message event waiting for the answer                                                                                                                                                                       |
| `risk-assessment/.../risk_assessment.bpmn`                                                                                | a service task doing the work, and one publishing the result                                                                                                                                                                            |
| `loan-approval/src/test/.../LoanApprovalIT.java`                                                                          | stands the other module in with a stub, which is all it takes                                                                                                                                                                           |
| `loan-approval/src/test/.../ModuleTestApplication.java`                                                                   | new, as in `module-multi`: boots the module through its auto-configuration                                                                                                                                                              |
| `loan-approval/src/test/.../TestApplication.java`                                                                         | deleted: `ModuleTestApplication.java` takes its place                                                                                                                                                                                   |
| `application/src/test/.../ModuleInteractionIT.java`                                                                       | new: both modules in one application, and the answer arriving at the waiting process                                                                                                                                                    |
| `pom.xml`                                                                                                                 | the modules `banking-api` and `risk-assessment`                                                                                                                                                                                         |
| `loan-approval/pom.xml`                                                                                                   | depends on `banking-api`                                                                                                                                                                                                                |
| `LoanApprovalProperties.java`, `loan-approval/src/main/resources/loan-approval/*.yaml`                                    | as in `module-multi`: `rating-provider`, and a module file per environment                                                                                                                                                              |
| `application-camunda8.yaml`                                                                                               | as in `module-multi`: `name-clash-avoidance: use-prefix`                                                                                                                                                                                |
| `application/src/main/resources/application.yaml`                                                                         | as in `module-multi`: logs everything below `blueprint` at INFO                                                                                                                                                                         |
| `application/src/test/.../ApplicationSmokeTest.java`, `ModuleConfigurationPerProfileIT.java`, `BeanNamesPerModuleIT.java` | as in `module-multi`: the module file of the active profile and the bean names are tested                                                                                                                                               |
| `application/pom.xml`                                                                                                     | depends on `risk-assessment` as well, and the JAR is called `online-banking`. The profiles are set for every test of the module, because two application contexts in one JVM would mean two embedded engines competing for one database |

Everything else is `module-multi`: the auto-configurations, the bean naming, the module
configuration per environment, the way the BPMS is chosen.

## Running it

Requires a JDK 21 or newer. Camunda 7 is embedded, so nothing else has to run:

```bash
mvn install verify
```

To run it on another BPMS, pick another Maven profile. Not one line of Java changes:

```bash
mvn install verify -Pcamunda8
```

Camunda 8 is a remote engine, so a cluster has to run. Its address is in
`application/src/main/resources/application-camunda8.yaml`, and the test of each module has a
copy.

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

One URL starts something, and it is the only one:

```
http://localhost:8080/loan-approval/api/start?amount=6000
```

The risk assessment has no start endpoint, on purpose. The other module asks it, and a second
way in would invite exactly the shortcut this blueprint argues against. You can look at what it
did, under the same id:

```
http://localhost:8080/risk-assessment/api/{id}
```

The log shows the whole interaction. The order is worth reading:

```
Loan approval '0f7c…' started
Credit rating of loan approval '0f7c…' is 60
Risk assessment requested for loan approval '0f7c…'
Risk assessment of case '0f7c…' started
Risk score of case '0f7c…' is 30
Risk assessment of case '0f7c…' published
Loan approval '0f7c…' knows its risk score: 30
```

Two processes, two aggregates, and between them one method call and one event.

Camunda 7 serves its own web applications, and the `camunda7` profile of this blueprint
configures a user for them. They show the two processes side by side, and nothing between them:
no message flow, no call activity, no relation the engine knows about. There the names carry
the prefix of their module, as `module-multi` explains. The
[adapter's wiki](https://github.com/vanillabp/camunda7-adapter/wiki/Cockpit-Tasklist-and-Admin)
says where they are served and how to log in.

## How it works

|                               File                                |                                                 Role                                                 |
|-------------------------------------------------------------------|------------------------------------------------------------------------------------------------------|
| `banking-api/.../RiskAssessments.java`                            | the interface the asking module compiles against and the answering module implements                 |
| `banking-api/.../RiskAssessed.java`                               | the event carrying the answer back                                                                   |
| `.../loanapproval/Service.java`                                   | asks through the interface, and puts the answer onto its own aggregate                               |
| `.../loanapproval/RiskAssessedListener.java`                      | takes the event and hands it to the business code, which correlates the message                      |
| `.../loanapproval/Workflow.java`                                  | correlates `RiskAssessed`; the only class using `ProcessService` in this module                      |
| `loan-approval/.../processes/<adapter-id>/loan_approval.bpmn`     | asks in a service task, waits in a message event, and names neither the other module nor its process |
| `.../riskassessment/Service.java`                                 | implements the interface, runs its own process, publishes the result                                 |
| `risk-assessment/.../processes/<adapter-id>/risk_assessment.bpmn` | does the work, then publishes: the answer leaves the module at a task the model shows                |
| `application/src/test/.../ModuleInteractionIT.java`               | both modules in one application: the answer reaches the waiting process                              |
| `loan-approval/src/test/.../LoanApprovalIT.java`                  | the asking module alone. A stub stands in for the other one                                          |
| `risk-assessment/src/test/.../RiskAssessmentIT.java`              | the answering module alone, called exactly as the other module calls it                              |

The order of events: the process of the loan approval reaches *Request risk assessment*. Its
handler calls `RiskAssessments#request`. That call ends in the other module, which starts a
process of its own. The first process moves on to its message event and stops there. Later the
second process finishes and publishes `RiskAssessed`. Later means a transaction later, a thread
later, and on a remote engine maybe a second later. The listener of the first module turns the
event into `correlateMessage`. The waiting process goes on, with the score on its own
aggregate.

Two things about that sequence are worth noticing. The answer arrives **after** the asking task
has committed, and that makes it safe. A module which answered inside the call would correlate
a message for a process which has not reached its waiting point yet. And nothing in either BPMN
model says any of this. Remodel one process, and the other one does not notice.

**What this blueprint deliberately does not show:** the same interaction with an asynchronous
service task instead of a message event. The asking process would then stay in the task.
`ProcessService#completeTask` would complete it when the answer arrives.
[`bpmn-async-task`](https://github.com/vanillabp-blueprints/bpmn-async-task-springboot) covers
this. The border between the modules would be the same interface and the same event. Only the
way the waiting is modelled changes.

## Documentation

- [Workflow modules](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules): what a workflow module is, its ID, and where its BPMN files are looked for
- [Defining a workflow module](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules-in-Spring-Boot#defining-a-workflow-module): the marker file, the resource conventions and the module's own configuration files
- [Publishing a workflow module](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules-in-Spring-Boot#publishing-a-workflow-module-it-brings-its-own-wiring): the auto-configuration recipe, the symptoms without it, and the names which collide once two modules meet
- [How name clashes are avoided](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules#how-name-clashes-are-avoided): the three modes, and why changing the mode is a migration
- [Configuration of a workflow module](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules#configuration): the file names, the profiles and the priority order
- [Workflow aggregates](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates): why there are no process variables
- the wiki of the [BPMS adapter](https://github.com/vanillabp/adapter-platform-integration/wiki/BPMS-adapters) you use: how a BPMN task has to be modelled for that engine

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

        https://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software distributed under the
License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
either express or implied. See the License for the specific language governing permissions
and limitations under the License.
