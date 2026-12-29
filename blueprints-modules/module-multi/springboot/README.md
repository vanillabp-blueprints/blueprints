![Header](./readme/vanillabp-headline.png)

# An application built from several workflow modules

[![Apache License V.2](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)

One workflow module is a JAR. Two make an application built out of parts, and that changes
three things. The modules need namespaces of their own. Their identifiers have to be kept apart
inside the BPMS (business process management system). And each of them has to bring its wiring
along, instead of relying on where the application happens to sit in the package tree. A delta
on top of `module-single`.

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

The application in this blueprint contains no code. Not a scan, not a configuration of a
module, not a single import. It is a POM with two dependencies. The modules bring everything
else themselves.

## What this blueprint shows

![The loan approval process](docs/loan_approval.png)

![The loan repayment process](docs/loan_repayment.png)

Two use cases of an online banking application: a loan is approved, and later it is paid back.
Each is a workflow module of its own, with its own process, its own aggregate and its own
configuration. Neither imports a class of the other.

### Each module wires itself

A Spring Boot application scans its own package and everything below it. Relying on that works
as long as the application sits above the module. It stops working as soon as a module is what
it is meant to be: a JAR from somewhere else, published by another team, in a package this
application never heard of. So no blueprint relies on it, and with two modules it shows why.

Each module brings an auto-configuration, in its sub-package `config`:

```java
@AutoConfiguration
@ComponentScan(
    basePackageClasses = Service.class,
    nameGenerator = LoanApprovalBeanNames.class)
@EntityScan(basePackageClasses = Service.class)
@EnableJpaRepositories(
    basePackageClasses = Service.class,
    nameGenerator = LoanApprovalBeanNames.class)
@EnableConfigurationProperties(LoanApprovalProperties.class)
public class LoanApprovalAutoConfiguration {
}
```

Every scan names the package of the module by its `Service`. Without that, a scan searches
the package of its own class, and that is only `config`.

which is which is registered in the file Spring Boot reads from every JAR on the classpath:

```
META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports
```

That is the whole recipe, and it is the same in both modules. Together with
`META-INF/workflow-module`, these are the only two resources of a module which are not below
its own directory. The platform prescribes both locations.

**What happens without it** is worth knowing, because the symptom does not name the cause.
VanillaBP scans the classpath for `@WorkflowService` classes itself. So it finds the process
and deploys its BPMN, but not the beans behind it. The application then fails while it wires a
task to the method which implements it. The message names a missing bean, not a missing module.

**The module's own test boots it the same way.** `ModuleTestApplication` is a
`@SpringBootConfiguration` with `@EnableAutoConfiguration` and no component scan at all. Its
auto-configuration wires the module, exactly as in an application which uses it. A scan there
would test a wiring nobody uses. It would also register every bean twice, once under the
scanned name and once under the generated one.

### Two modules, one classpath, one engine

Nothing isolates two workflow modules from each other. They share a classpath, a database, an
HTTP port and a BPMS. So everything they name has to be unique. This blueprint shows where that
hurts:

- **Java packages and resources.** `blueprint.workflowmodule.loanapproval` and
  `blueprint.workflowmodule.loanrepayment`, and below `src/main/resources` one directory per
  module ID. A resource at the classpath root works in an application with one module and
  collides in this one. That is why the rule exists before it hurts.
- **Bean names.** Every use case of the reference structure has a class called `Service` and
  one called `ApiController`, and Spring names a bean after its class. So the second module to
  be registered ends the boot with *conflicts with existing, non-compatible bean definition*, a
  message about a name nobody wrote. That is why each module generates its bean names as
  `<workflow-module-id>_<SimpleName>`, so they read `loan-approval_Service` and
  `loan-repayment_Service`. It takes one class per module which says which module it is
  (`LoanApprovalBeanNames`). The same generator covers the repositories. From then on a stack
  trace or an actuator listing shows these names. `BeanNamesPerModuleIT` keeps it that way,
  because the default names work only until somebody adds a third module.
- **JPA entities.** Both aggregates are called `Aggregate`, and one persistence unit cannot
  hold two entities of that name. `@Entity(name = "LoanRepayment")` gives the second one a name
  of its own. The tables differ anyway.
- **HTTP paths.** `/loan-approval/api/...` and `/loan-repayment/api/...`, each named after its
  module. Each module writes its paths in an OpenAPI file of its own,
  `src/main/resources/<module-id>/openapi/<module-id>.yaml`, and generates its own interface from
  it.
- **Identifiers inside the BPMS.** Two modules may use the same BPMN process ID or message
  name, and that is allowed. `name-clash-avoidance` keeps them apart. In this blueprint it
  stops being a footnote.

### Keeping identifiers apart in the BPMS

This blueprint sets one mode and explains the others, because the operator makes this choice,
not the code:

```yaml
vanillabp:
  adapters:
    camunda7:
      name-clash-avoidance: use-prefix
```

- `use-prefix`: VanillaBP puts the workflow module ID in front of every identifier before it
  reaches the engine, and strips it off again on the way back. Nothing else notices. The BPMN
  files, the business code and the configuration all keep the plain names. No tenant is
  involved, which matters on a BPMS licensed per tenant.
- `by-adapter`: the engine's own isolation, a tenant per workflow module. This separation is
  stronger, and it costs more.
- `none`: nothing is scoped, and the application promises that its identifiers are unique. The
  adapter warns about it at startup. You give that promise with
  `vanillabp.adapters.<adapter-id>.accept-unscoped-identifiers: true`.

**Changing the mode later is a migration, not a setting.** A running workflow is found by the
identifiers it was started with. So a switch makes running workflows unreachable. The way
across is a second adapter ID which differs only in this setting, put first in
`vanillabp.prioritized-adapters`. New workflows start in the new mode, and the running ones
finish in the old one.
[The wiki](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules#how-name-clashes-are-avoided)
has the details.

### Shared code, and what must never be shared

`banking-commons` is a library JAR both modules depend on. It holds a value object (`Money`)
and a client for a system next door (`CustomerDirectory`). It wires itself the same way a
module does, for the same reason.

It holds what has no opinion about a business case: technical helpers, value objects, and
clients for systems both use cases talk to.

**What must never be shared:**

|        Never shared         |                                     Why                                     |
|-----------------------------|-----------------------------------------------------------------------------|
| a workflow aggregate        | it is the state of one business case, and sharing it merges the two         |
| a BPMN model                | a process belongs to exactly one module, and a copy is cheaper than a link  |
| a `ProcessService`          | it is typed by the aggregate, so sharing it means sharing that              |
| a `@WorkflowTask` handler   | it implements a task of one process, and that process belongs to one module |
| an entity of another module | it makes one module's schema the other one's contract                       |

Two modules which need the same aggregate are one module, not two. Two modules which need to
talk to each other are a different blueprint,
[`module-interaction`](https://github.com/vanillabp-blueprints/module-interaction-springboot).
The answer there is an API, never a shared class.

### A module brings its configuration per environment

Next to `loan-approval/loan-approval.yaml` are `loan-approval-test.yaml` and
`loan-approval-prod.yaml`. The active profile decides which of them applies on top of the base
file. Values only the module knows stay with the module. The application adds what really
depends on the environment. Secrets come from outside the JAR.

The profile is part of the **file name**. Inside a module's configuration file
`spring.config.activate.on-profile` has no effect. So a YAML file with several documents would
silently deliver the wrong value. `ModuleConfigurationPerProfileIT` is the test which would
notice.

Who owns the schema belongs in this list, and this blueprint leaves it out on purpose. A module
which needs tables should manage them itself, set up by its auto-configuration. Showing that
means bringing in a migration tool, which changes what this blueprint is about. So it stays
with `ddl-auto`, and the topic gets blueprints of its own.

## Delta to the base blueprint

Compared to [`module-single`](https://github.com/vanillabp-blueprints/module-single-springboot):

|                                  File                                  |                                             What is different                                              |
|------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------|
| `loan-repayment/`                                                      | the second workflow module, same structure, other use case, no shared code with the first                  |
| `banking-commons/`                                                     | the library both modules use, plus the auto-configuration contributing its bean                            |
| `pom.xml`                                                              | the modules `banking-commons` and `loan-repayment`                                                         |
| `application/pom.xml`                                                  | depends on `loan-repayment` as well, and the JAR is called `online-banking`                                |
| `loan-approval/pom.xml`                                                | depends on `banking-commons`                                                                               |
| `.../loanapproval/config/LoanApprovalAutoConfiguration.java`           | names the beans and the repositories after the module, and enables the properties class                    |
| `.../loanapproval/*.java`                                              | beans named after the module, and a loan request which names a customer                                    |
| `loan-approval/openapi/loan-approval.yaml`                             | the start URL takes a `customerId`                                                                         |
| `loan-approval/src/main/resources/loan-approval/loan-approval.yaml`    | `rating-provider`, which each environment sets to its own value                                            |
| `loan-approval/.../loan-approval-test.yaml`, `loan-approval-prod.yaml` | new: the module's configuration per environment                                                            |
| `application/src/main/resources/application-camunda7.yaml`             | `name-clash-avoidance: use-prefix`, because two modules can collide                                        |
| `application/src/main/resources/application-camunda8.yaml`             | `name-clash-avoidance: use-prefix` as well                                                                 |
| `application/src/main/resources/application.yaml`                      | logs everything below `blueprint` at INFO, because the application moved out of `blueprint.workflowmodule` |
| `application/src/test/.../ApplicationSmokeTest.java`                   | asserts one `ProcessService` per module instead of "at least one"                                          |
| `application/src/test/.../ModuleConfigurationPerProfileIT.java`        | new: proves that the module file of the active profile is the one that applies                             |
| `application/src/test/.../BeanNamesPerModuleIT.java`                   | new: fails if a bean of a module loses the name of its module                                              |
| `loan-approval/src/test/.../ModuleTestApplication.java`                | new: boots the module through its auto-configuration and scans nothing                                     |
| `loan-approval/src/test/.../TestApplication.java`                      | deleted: `ModuleTestApplication.java` takes its place                                                      |

Everything else is the base blueprint: the wiring classes, the tests of the modules, the way
the BPMS is chosen.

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

Two URLs start something, one per workflow module:

```
http://localhost:8080/loan-approval/api/start?customerId=C-1001&amount=5000
http://localhost:8080/loan-repayment/api/start?customerId=C-1002&amount=6000
```

Each answers with the ID of the case it started and logs the URL which shows the result:

```
Loan approval '0f7c…' started: Ada Lovelace asks for 5,000 EUR
Credit rating of loan approval '0f7c…' is 50
Show the result -> http://localhost:8080/loan-approval/api/0f7c…
```

The names in those lines come from `banking-commons`. This is the shortest way to show what a
shared library is for: both modules ask the same directory the same question.

Camunda 7 serves its own web applications, and the `camunda7` profile of this blueprint
configures a user for them. They are also where prefixing becomes visible: the deployed
processes are named `loan-approval__loan_approval` and `loan-repayment__loan_repayment` there,
while everything in this repository keeps calling them `loan_approval` and `loan_repayment`.
Where they are served and how to log in is in the
[adapter's wiki](https://github.com/vanillabp/camunda7-adapter/wiki/Cockpit-Tasklist-and-Admin).

## How it works

|                                 File                                 |                                           Role                                           |
|----------------------------------------------------------------------|------------------------------------------------------------------------------------------|
| `application/pom.xml`                                                | the whole application: two module dependencies and the BPMS profile deciding the adapter |
| `application/.../Application.java`                                   | boots; its package is deliberately not above the modules                                 |
| `application/src/main/resources/application.yaml`                    | the database and the profile, and nothing about either module                            |
| `loan-approval/.../config/LoanApprovalAutoConfiguration.java`        | what the module contributes: beans, entities, repositories, properties                   |
| `loan-approval/src/main/resources/META-INF/spring/...imports`        | makes that class an auto-configuration Spring Boot picks up from the JAR                 |
| `loan-approval/src/main/resources/loan-approval/loan-approval*.yaml` | the module's configuration, one file per environment, named by profile                   |
| `loan-repayment/...`                                                 | the same structure once more, for the second use case                                    |
| `banking-commons/.../Money.java`, `.../CustomerDirectory.java`       | the shared library: a value object and a client, nothing a process is made of            |
| `banking-commons/.../config/BankingCommonsAutoConfiguration.java`    | contributes the client, and steps aside for an application which brings its own          |
| `application/src/test/.../ApplicationSmokeTest.java`                 | boots the application and counts the modules: one `ProcessService` bean per module       |
| `application/src/test/.../ModuleConfigurationPerProfileIT.java`      | proves the module file of the active profile wins over the module's base file            |
| `loan-approval/src/test/.../LoanApprovalIT.java`                     | the module's own test, against the module alone, exactly as in the base blueprint        |

The order of events inside a module is the one of the base blueprint. The second module does
not change it. The API calls `Service`, and `Service` tells `Workflow` what happened. VanillaBP
stores the aggregate and starts the process in the same transaction. The service task arrives
in `WorkflowTaskHandler`.

What is new happens before any of that. Spring Boot reads the auto-configuration imports of
every JAR, and each module contributes its beans. VanillaBP finds two workflow modules, deploys
the BPMN files of both, and creates one `ProcessService` per aggregate. Add a third module, and
none of the existing files change.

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
