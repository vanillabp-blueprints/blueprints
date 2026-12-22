![Header](./readme/vanillabp-headline.png)

# A simulator plays the systems around a workflow module

[![Apache License V.2](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)

A workflow module talks to other systems, and its tests need those systems to answer. This
blueprint gives them one small application of its own, the simulator. The application under
test mocks nothing: its real adapters talk to the simulator the way they later talk to the real
systems. A profile decides which of the two they talk to. A delta on top of `module-single`.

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

![The loan approval process](docs/loan_approval.png)

A loan approval which needs three systems around it. Each one is connected in another way:

1. A credit rating, over REST and synchronous. The application asks and gets the answer at
   once. It asks before the workflow starts, while the customer waits.
2. An e-signature service, over REST with a callback. The service task "Send contract for
   signing" hands the contract over. Later the service calls an endpoint of the application,
   and the application correlates the message the workflow waits for in "Contract signed".
3. The Business Cockpit. The cockpit adapter reports the user task "Prepare contract" there.

All three are played by the simulator in `simulator/application/`, an application of its own. It plays
the cockpit by extending the dev shell simulator of the Business Cockpit, so the cockpit
adapter reports to it as to a real cockpit. The two other systems it plays itself.

The simulator is not a Quarkus application. The dev shell simulator it extends is written for
another platform, so the simulator is written for that one as well, and its two `server`
modules with it. Their POMs say so, and they do not take the POM of the blueprint as their
parent. For the application this does not matter. The build packages the simulator as a
runnable JAR, and the application and the tests talk to it over HTTP only. No class of the
simulator is on their classpath. That is no different from a real system, which may run on
any platform.

### Hexagonal architecture: the module knows ports, not systems

The workflow module does not know the credit rating or the e-signature service. It knows two
interfaces, and each is named after the role the system plays: `CreditRating` and
`ContractSigning`. These are the ports. They are plain Java in a Maven module of their own,
with the types the application wants to see. The product which plays the role is known only to
the adapter, which implements the port with a REST client:

```
external-systems/
├── credit-rating/
│   ├── credit-rating-api/   credit-rating.yaml, the API of the system
│   │   ├── client/          generated: CreditRatingApi as a client
│   │   └── server/          generated: CreditRatingApi as a server interface, for the simulator
│   ├── port/                CreditRating, CreditScore
│   └── rest-adapter/        CreditRatingRestAdapter, uses the generated client
└── e-signature/
    ├── e-signature-api/     e-signature.yaml and e-signature-callback.yaml
    │   ├── client/          generated: the client of the API, the interface of the callback
    │   └── server/          generated: the interface of the API, the client of the callback, for the simulator
    ├── port/                ContractSigning, ContractToSign, SignedContracts
    └── rest-adapter/        ContractSigningRestAdapter, CallbackController
```

The workflow module depends on the two `port` modules. The application depends on the
workflow module and on the two `rest-adapter` modules, the same way it chooses the BPMS
adapter. The callback goes the other way, but the dependency does not. The module implements
`SignedContracts`, an interface of the port. The adapter calls it and the module still knows
nothing about the adapter.

**Name the adapter after the system, not after the technology.** In this blueprint the
adapters are called `rest-adapter` (Maven: `credit-rating-rest-adapter`), because the systems
here are made up. In a real project an adapter is written for one particular system, so it is
named after that system: `sap-credit-rating-adapter`, `sign-now-e-signature-adapter`. Whether
it talks to the system over REST, SOAP or a message queue does not matter for the name. The port
keeps the name of the role (`CreditRating`), the adapter gets the name of the product which plays
it. A second product for the same role is then simply a second adapter next to the first.

Internal systems deserve ports as well, for two reasons. The code of the module speaks the language of the process. It says
`creditRating.scoreOf(customerId)`, not the path and the JSON of somebody's API. And a system
which looks fixed today may be gone in five years. Then one adapter is replaced, and the module
is not rewritten. And the split is what makes the simulator possible at all, because the same
adapter runs against both.

### Every API is an OpenAPI file, and its code is generated

The interface between the application and a system around it is written down once, as an
OpenAPI file. Nobody writes the Java code for it by hand. Each system gets a Maven module named
after its API, for example `credit-rating-api`. It holds the OpenAPI file and two modules
which generate Java code from it with the `openapi-generator-maven-plugin`:

- `client` is for the side which calls the API. Here that is the application: the REST adapter
  depends on it. The adapter builds the client with `RestClients` of the support library of the
  Business Cockpit, from the keys below `<system>.client`, for example
  `credit-rating.client.base-url` and `credit-rating.client.read-timeout`. A missing address stops
  the start, and the message names the key. Proxy, retries, TLS and OAuth are keys there as well,
  see [REST clients on Quarkus](https://github.com/vanillabp/business-cockpit/blob/main/support/README.md#rest-clients-on-quarkus).
- `server` is for the side which answers. Here that is the simulator: its controllers implement
  the generated interfaces.

The adapter calls the generated client and translates its types into the types of the port.
The simulator's controllers implement the generated interfaces and only add what the system
does. Neither side has a DTO, a path or a status code of its own for the API. If the OpenAPI
file changes, both sides are generated again, and the compiler shows where they no longer fit.

A system which calls back has two OpenAPI files, one per direction. `e-signature.yaml` is the
API of the e-signature service, which the application calls. `e-signature-callback.yaml` is the
API the application offers, which the service calls. The two modules follow the side, not the
file. `client` holds what the application needs: the client of `e-signature.yaml` and the
interface of `e-signature-callback.yaml`, which `CallbackController` implements. `server` holds
the opposite for the simulator: the interface of `e-signature.yaml` and the client of
`e-signature-callback.yaml`, which it calls back with.

The generator runs with the same settings for every `client` module. They are in the POM of
the blueprint:

|         Setting         |                                               Why                                                |
|-------------------------|--------------------------------------------------------------------------------------------------|
| `jaxrs-spec`            | the generated code is a Jakarta REST interface with `@Path`, `@GET` and `@POST`                  |
| `interfaceOnly`         | only the interfaces and the models, no application class                                         |
| `useTags`               | an interface per tag of the OpenAPI file, named after the tag                                    |
| `useSwaggerAnnotations` | off, so the generated code needs Jakarta REST, Jackson and the Jakarta annotations, nothing else |

Each execution adds `returnResponse`. A client gets the body (`false`), and an error status
comes as a `WebApplicationException`. The callback interface returns a `Response` (`true`), so
the endpoint decides its status.

The REST client of Quarkus implements a generated client interface while the application is
built. The adapter builds the client with `RestClients` of the support library of the Business
Cockpit, from the keys below `<system>.client`. The callback endpoint is a bean which implements the generated callback interface.
Quarkus finds both only in an index, so every `client` module and every adapter writes one
with the `jandex-maven-plugin`.

The `server` modules are generated for the platform of the simulator, and their POMs carry
their own settings.

### Two kinds of simulator

The `bpmn-*` blueprints have a `Simulator` class in their tests as well. That one is a stand-in
bean on the level of the port. It replaces the adapter inside the test, and it shows the aspect
of the blueprint without anything around it. The simulator here is a different thing. It is a
process of its own, and the real adapters talk to it over HTTP. The stub shows an aspect. The
simulator proves the adapters.

### The test API knows nothing about the workflow

Every simulated system has two interfaces. The first is the API of the real system, the one the
adapters talk to. Its controllers implement the interfaces generated from the OpenAPI files in
`external-systems/*/*-api/`. The second is the test API below
`/simulator/test-api/{system}/{action}`. Tests and people use it to prepare data and to make a
system act. It is an OpenAPI file as well, in the Maven module `simulator/api`. The
simulator implements the interfaces of its `server` module, and the tests call it through its
`client` module:

|                                      URL                                       |                                What it does                                 |
|--------------------------------------------------------------------------------|-----------------------------------------------------------------------------|
| `/simulator/test-api/credit-rating/next-id`                                    | reserves a customer id nobody used before                                   |
| `/simulator/test-api/credit-rating/create-rating?customerId=...&score=...`     | makes the credit rating know a customer                                     |
| `/simulator/test-api/e-signature/envelope?contractId=...`                      | shows what the e-signature service was given                                |
| `/simulator/test-api/e-signature/sign?contractId=...`                          | signs the contract, calls the application back, and shows its answer        |
| `/simulator/test-api/e-signature/send-callback?contractId=...&callbackUrl=...` | reports a signature to an address, also of a contract the service never got |
| `/simulator/test-api/status`                                                   | says that the simulator runs                                                |

The test API creates data in a system and makes the system do what the real one does. It
knows nothing about loans or workflows. Which steps a loan approval needs, and in which order,
only the test knows. A test API which knows the process breaks with every change of the model.

The caller gives the ids, or it reserves one with `next-id`. Reserving matters: a `next-id`
which only reads the next free number gives two tests the same customer, and then the tests
cannot run at the same time.

All actions are GET requests, like the API of the application. So a person can sign a contract
in the browser, and a test uses the same URLs.

### No test waits for a clock

The simulated e-signature service does not sign after some seconds. It signs when somebody
calls `sign`. And the test does not wait a fixed time either. It waits until the workflow
aggregate shows the next state: the credit score is there, the contract was sent, the contract
is signed. So the test is as fast as the application, and it is not flaky on a slow machine.

### A missing system is a 503 which names its role

The credit rating is asked while the user waits. If it does not answer, the adapter throws
`CreditRatingUnavailableException`, and the API of the module answers with a 503:

```json
{"status": 503, "title": "Service Unavailable", "detail": "The credit rating does not answer. Try again later.", "externalSystem": "credit-rating"}
```

It names the role, not the product. The user learns that the application works and a system it
needs does not. Inside the service task "Send contract for signing" the case is different. Nobody
waits there, so the task fails and the BPMS decides what happens next, as for every service task.

### These tests are the end-to-end tests

The integration test of the workflow module goes through every interface the module has: its
API, the cockpit and the two systems around it. A system without a user interface needs no more
than that. These integration tests are its end-to-end tests. Where a module has a user
interface, the tests of that interface come on top.

### The simulator acts like the real system

The simulator plays the environment, and the test plays the people. The application talks only
to the simulator, is called back by it, and is used by the test through its API. A simulated
system answers the way the real one does. The test API only adds what a test cannot reach
through the application. A test which wants to see a report about a contract the application
never sent asks for it with `send-callback`. It does not call the callback of the application
itself. The report comes from the simulator, the same way it later comes from the real service.

There are two ways to control a simulated system: the data the application sends it, and calls
of the test API. This blueprint needs only the test API. The blueprint `module-process-driver`
shows the other way as well: there the name of the signer decides whether the e-signature
service signs, declines, fails or never answers. That way a test also shows how the application
copes with a system which misbehaves.

## Delta to the base blueprint

Compared to [`module-single`](https://github.com/vanillabp-blueprints/module-single-quarkus):

|                                                File                                                |                                                                                                What is different                                                                                                |
|----------------------------------------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `external-systems/*/port/`                                                                         | new: one Maven module per system, the interface named after its role and its types                                                                                                                              |
| `external-systems/*/rest-adapter/`                                                                 | new: one Maven module per system, the REST client and the producer of its bean                                                                                                                                  |
| `external-systems/*/*-api/`                                                                        | new: the OpenAPI files of each system, and the client and server code generated from them                                                                                                                       |
| `simulator/pom.xml`                                                                                | new: groups the test API and the application of the simulator                                                                                                                                                   |
| `simulator/api/`                                                                                   | new: the OpenAPI file of the test API, and the client and server code generated from it                                                                                                                         |
| `simulator/application/`                                                                           | new: the simulator, an application of its own which extends the dev shell simulator                                                                                                                             |
| `pom.xml`                                                                                          | the new modules, `simulator` with `api` and `application`, the versions of the cockpit adapters, and the OpenAPI generator managed for all of them                                                              |
| `loan-approval/pom.xml`                                                                            | the ports instead of adapters, the support library of the cockpit, the start of the simulator, the cockpit adapters, and the client of the module API which the build generates for the test                    |
| `loan_approval.bpmn`                                                                               | a user task which prepares the contract, a service task which sends it for signing, and a message event for the signature                                                                                       |
| `.../loanapproval/WorkflowTaskHandler.java`                                                        | the methods of the new tasks, and the details of the user task for the cockpit                                                                                                                                  |
| `.../loanapproval/Workflow.java`                                                                   | completes the user task and correlates the signature                                                                                                                                                            |
| `.../loanapproval/model/Aggregate.java`                                                            | the customer, the credit score, the open task, the interest rate and the state of the contract                                                                                                                  |
| `.../loanapproval/Service.java`                                                                    | asks the credit rating before the workflow starts, and hands the contract over                                                                                                                                  |
| `.../loanapproval/SignedContractsHandler.java`                                                     | new: the way back from the e-signature service into the module                                                                                                                                                  |
| `.../loanapproval/ApiController.java`                                                              | answers 503 with the role of the system when the credit rating does not answer                                                                                                                                  |
| `.../openapi/loan-approval.yaml`                                                                   | the API of the module, with the answer and the 503, as an OpenAPI file                                                                                                                                          |
| `LoanApprovalProperties.java`, `loan-approval/src/main/resources/loan-approval/loan-approval.yaml` | `minimum-credit-score` instead of `rating-scale`, and the settings of the cockpit for the module                                                                                                                |
| `loan-approval/src/test/.../LoanApprovalIT.java`                                                   | a loan request through all three systems, the early declines, a signature which arrives twice, and a report of an unknown contract which the simulator sends. It calls the module API with the generated client |
| `loan-approval/src/test/.../SimulatorTestApi.java`                                                 | new: the generated client of the test API, and a client of the cockpit API the simulator plays                                                                                                                  |
| `loan-approval/src/test/.../SimulatorExtension.java`                                               | new: skips without a simulator, and prints its log when a test fails                                                                                                                                            |
| `loan-approval/src/test/.../SuppressOutputExtension.java`                                          | new: shows the output of a test only when it fails, together with the log of the simulator                                                                                                                      |
| `loan-approval/src/test/resources/application.yaml`                                                | a short outbox poll interval, and logs everything below `blueprint`                                                                                                                                             |
| `loan-approval/src/test/.../EverySystemIsTheSimulator.java`                                        | new: points every adapter at the simulator before the application under test starts                                                                                                                             |
| `application/src/main/resources/application-local.yaml`                                            | new: every adapter talks to the simulator                                                                                                                                                                       |
| `application/src/main/resources/application-real.yaml`                                             | new: every adapter talks to the real system, addresses from the environment                                                                                                                                     |
| `application/pom.xml`                                                                              | the two REST adapters, the cockpit adapter of each BPMS, and the profile `local` for the unit tests and `real` for the integration tests                                                                        |
| `application/src/main/resources/application.yaml`                                                  | activates the profile of the external systems next to the BPMS, and logs everything below `blueprint`                                                                                                           |
| `application/src/test/.../ExternalSystemUnavailableIT.java`                                        | new: the 503 a user gets when the credit rating is missing                                                                                                                                                      |
| `LoanApprovalModuleDetails.java`                                                                   | new: names the groups which see the module in the cockpit, the group `LOAN_OFFICER` of the demo user                                                                                                            |

## Running it

Requires a JDK 21 or newer. The build starts the simulator for the integration tests and stops
it when the build ends. Camunda 7 is embedded, so nothing else has to run:

```bash
mvn verify
```

To run it on another BPMS, pick another Maven profile. Not one line of Java changes:

```bash
mvn verify -Pcamunda8
```

Camunda 8 is a remote engine, so a cluster has to run. Its address is in
`application/src/main/resources/application-camunda8.yaml`, and the test of the module has a
copy. The Maven profile makes the config profile of the same name a parent of the profile the
application runs in, so that file applies in every profile.

[Operaton](https://operaton.org), the open source successor of Camunda 7, is embedded as well
and needs nothing else either. The BPMN files are the ones of Camunda 7, because Operaton reads
their `camunda:` attributes:

```bash
mvn verify -Poperaton
```

[CIB seven](https://cibseven.org), a fork of Camunda 7 made by CIB software, is embedded as
well and needs nothing else either. The BPMN files are the ones of Camunda 7, because CIB seven
reads their `camunda:` attributes:

```bash
mvn verify -Pcibseven
```

The POM of the workflow module starts the simulator on a free port, writes its log to
`loan-approval/target/simulator.log`, and tells the tests where it is. A failing test prints the
lines the simulator logged while the test ran. To run the tests against a simulator you started
yourself, for example to debug it, name its address. The build still starts its own simulator,
and the tests use yours:

```bash
mvn verify -Dsimulator.base-url=http://localhost:8079
```

A test started in the IDE looks for a simulator at `http://localhost:8079`. When nobody answers
there, it is skipped, and the message says how to start one.

To try it in a browser, build once and start the simulator and the application, each in a
terminal of its own:

```bash
mvn install -DskipTests
java -jar simulator/application/target/simulator-application-1.0.0-SNAPSHOT-runnable.jar
mvn -pl application quarkus:dev
```

`quarkus:dev` opens a debug port, 5005. If a second application runs in dev mode on the same
machine, both want that port. Start the second one with `-Ddebug=false`, or give it a port of
its own with `-Ddebug=5006`.

The config profile `local` is a parent of the profile the application runs in, so every
adapter talks to the simulator. Request a
loan for a customer the simulated credit rating knows from the start:

```
http://localhost:8080/loan-approval/api/request?customerId=C-1001&amount=5000
```

The customer `C-1002` has a low score, so the same request for that customer is declined at
once. For `C-1001` the workflow starts, and the application logs where to go on:

```
Loan approval '0f7c…' started: customer 'C-1001' asks for 5000 with a credit score of 720
Loan approval '0f7c…' waits for its contract. Continue with:
  Prepare the contract -> http://localhost:8080/loan-approval/api/0f7c…/prepare-contract/4711?interestRate=3.5
```

The cockpit shows the same user task. The simulator answers the official API of the cockpit,
for example `http://localhost:8079/official-api/gui/api/v1/usertask/4711`. Open the URL which
prepares the contract. The application hands it to the e-signature service, and now the simulator logs
where to go on:

```
Contract '0f7c…' waits for the signature of 'C-1001'. Sign it -> http://localhost:8079/simulator/test-api/e-signature/sign?contractId=0f7c…
```

Open that URL, and the simulator calls the application back. The workflow ends, and the
application logs the URL which shows the loan approval.

To run the application against the real systems, switch to the profile `real` and give it their
addresses:

```bash
QUARKUS_PROFILE=prod,real CREDIT_RATING_URL=... E_SIGNATURE_URL=... \
  E_SIGNATURE_CALLBACK_URL=... BUSINESS_COCKPIT_URL=... \
  java -jar application/target/quarkus-app/quarkus-run.jar
```

`local` stays a parent profile, but a profile the application runs in wins over its parents. So
every address of `real` replaces the one of `local`. Each missing variable stops the start, and
the message names the key in `application-real.yaml` which has no value then.

## How it works

|                                                 File                                                  |                                              Role                                               |
|-------------------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------------------|
| `.../loanapproval/ApiController.java`                                                                 | the GET request which asks for a loan, and the 503 when the credit rating is missing            |
| `.../loanapproval/Service.java`                                                                       | asks `creditRating`, starts the workflow, hands the contract to `contractSigning`               |
| `external-systems/credit-rating/rest-adapter/.../CreditRatingRestAdapter.java`                        | calls the generated client, and turns its answer into a `CreditScore`                           |
| `.../loanapproval/WorkflowTaskHandler.java`                                                           | the user task, the service task, and the details the cockpit shows                              |
| `external-systems/e-signature/rest-adapter/.../ContractSigningRestAdapter.java`                       | hands the contract over with the generated client, and the address for the callback             |
| `simulator/application/src/main/java/blueprint/simulator/esignature/ESignatureTestApiController.java` | signs on request and calls the application back with the generated callback client              |
| `external-systems/e-signature/rest-adapter/.../CallbackController.java`                               | implements the generated callback interface and calls `SignedContracts`                         |
| `.../loanapproval/SignedContractsHandler.java`                                                        | implements `SignedContracts` and calls `Service`                                                |
| `.../loanapproval/Workflow.java`                                                                      | starts the workflow, completes the user task, correlates "Contract signed"                      |
| `simulator/application/src/main/java/blueprint/simulator/SimulatorApplication.java`                   | the simulator, which extends the dev shell simulator of the cockpit                             |
| `loan-approval/src/test/.../EverySystemIsTheSimulator.java`                                           | the addresses of the simulator and the port of the application, before it starts                |
| `loan-approval/src/test/.../LoanApprovalIT.java`                                                      | the whole loan approval against the simulator, and the cases where it is declined               |
| `application/src/test/.../ExternalSystemUnavailableIT.java`                                           | the profile `real` with no system there, and the 503 a user gets                                |
| `.../loanapproval/config/LoanApprovalModuleDetails.java`                                              | names the groups which see the module in the cockpit: the group `LOAN_OFFICER` of the demo user |

The order of events: the API asks `Service` for a loan. `Service` asks the credit rating through
its port. Like every method of `Service`, this runs in a transaction, so a database connection
waits for the answer, but only as long as the adapter's short timeout allows. A good score
starts the workflow. The user task "Prepare contract" arrives in `WorkflowTaskHandler`, and the
cockpit adapter reports it to the cockpit. The API completes it. The service task hands the
contract to the e-signature service and notes it in the aggregate. The test waits for that note
and then signs through the test API. The simulator posts the callback, the adapter calls
`SignedContracts`, and `Workflow` correlates the message. The workflow ends.

## Documentation

- [Workflow modules](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules): what a workflow module is, and where its BPMN files are looked for
- [Defining a workflow module](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules-in-Quarkus#defining-a-workflow-module): the marker file, the resource conventions and the module's own configuration files
- [Workflow aggregates](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates): why there are no process variables, and why the test waits for the aggregate
- [spi-for-java](https://github.com/vanillabp/spi-for-java): starting workflows, completing user tasks and correlating messages
- [Connecting a workflow module](https://github.com/vanillabp/business-cockpit/wiki/Connecting-a-workflow-module): how a workflow module reports to the Business Cockpit
- [The dev shell simulator](https://github.com/vanillabp/business-cockpit/wiki/Developing-UI-components-locally#the-dev-shell-simulator): the part of the cockpit the simulator extends
- the wiki of the [BPMS adapter](https://github.com/vanillabp/adapter-platform-integration/wiki/BPMS-adapters) you use: everything specific to that engine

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
