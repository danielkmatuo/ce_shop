# CE Shop — Distributed E-commerce

Academic project for the Distributed Systems course at UFABC. A terminal-based shop implemented in Java, using Java RMI for remote calls and Apache ZooKeeper for shared state and distributed coordination.

[Português](#português)

## Requirements

- Java JDK 21 (the development version).
- Apache ZooKeeper 3.9.7 binary distribution, containing `lib/`.
- Bash on Linux or Command Prompt (CMD) on Windows.
- Python 3 is optional and is only needed for the Python test runner.

Set `ZK_HOME` to the root directory of the extracted ZooKeeper distribution in each terminal used to run the application or tests.

Bash:

```bash
export ZK_HOME="/path/to/apache-zookeeper-bin"
```

Fish:

```fish
set -gx ZK_HOME "/path/to/apache-zookeeper-bin"
```

Windows CMD:

```bat
set "ZK_HOME=C:\path\to\apache-zookeeper-bin"
```

## Running the application

Run each command from the repository root in a separate terminal. The example uses two shop servers and a startup barrier of size 2.

| Terminal | Linux | Windows CMD |
|---|---|---|
| ZooKeeper | `./zoo.sh` | `zoo.bat` |
| Server A | `./server.sh localhost:2181 1099 2` | `server.bat localhost:2181 1099 2` |
| Server B | `./server.sh localhost:2181 1100 2` | `server.bat localhost:2181 1100 2` |
| Client | `./client.sh localhost:2181` | `client.bat localhost:2181` |

Wait for ZooKeeper to start before launching the servers. Wait for the servers to report that they are ready before launching clients. Start additional clients with the same client command. Server arguments are `<zkAddress> <rmiPort> [barrierSize]`. For a single-server demonstration, use barrier size 1. All servers in a given ZooKeeper runtime must use the same barrier size and distinct RMI ports.

The provided scripts target a local, single-computer demonstration. ZooKeeper uses a temporary data directory; restarting the ZooKeeper script creates a fresh shop. Restarting only a shop server while ZooKeeper remains running preserves the shared state.

## Client commands

| Command | Description |
|---|---|
| `LIST` | List all products and available stock. |
| `GET <id>` | Show product details. |
| `CART` | Show the current cart. |
| `ADD <id>` | Add one unit to the cart. |
| `REMOVE <id>` | Remove one unit from the cart. |
| `BUY` | Submit an asynchronous purchase. |
| `STATUS <orderId>` | Check whether an order is pending, completed or rejected. |
| `HELP` | Show available commands. |
| `EXIT` | Close the client. |

Example: `LIST`, `ADD 001`, `ADD 002`, `CART`, `BUY`, then `STATUS <orderId>` using the ID returned by `BUY`.

If an RMI call fails, the client attempts to reconnect on the next shopping command, retaining its client UUID. Check the cart before repeating `ADD` or `REMOVE`, since the failed call might already have changed it. When `BUY` reports an unconfirmed submission, repeat `BUY` to reuse its order UUID.

## Distributed systems concepts

| Concept | Application |
|---|---|
| Java RMI | Remote shopping operations. |
| Distributed barrier | Synchronizes initial server startup. |
| Distributed locks | Protect cart updates (per client) and stock (per product, shared by the leader's sales and `RESTOCK`; acquired in ascending id order to avoid deadlock). |
| Persistent FIFO queue | Stores pending purchase requests. |
| Leader election | Selects the sole purchase processor and enables replacement after failure. |
| Atomic transactions | Update inventory, order, cart and queue together. |
| Idempotency | Reuses persistent order IDs to avoid duplicate purchases. |
| Service discovery | Registers ready servers with ephemeral znodes. |
| Load balancing | Randomizes endpoint selection on connection or reconnection. |

ZooKeeper provides shared state and coordination; the clients perform shopping operations through RMI. Failed server registrations disappear when their ZooKeeper sessions expire.

## Automated tests

From the repository root, with `ZK_HOME` configured, choose one runner:

```bash
python3 tests/run_tests.py
# or, on Linux:
bash tests/run_tests.sh
```

On Windows CMD:

```bat
tests\run_tests.bat
```

The runners compile the application and launch isolated temporary ZooKeeper and shop server processes. No manually started application is required. They cover RMI, CLI commands, carts, locks, barriers, queues, purchases, concurrent stock contention, leader failover, discovery and persistence across shop-server restarts.

## Demonstration of failover

With two servers running, add products to a client's cart. Stop the server shown in that client's connection message. Execute `CART` to detect the failed call and execute `CART` again to reconnect. The cart should still be available. If the stopped server was the leader, observe the remaining server's election logs.

---

## Português

Projeto acadêmico da disciplina de Sistemas Distribuídos da UFABC. Loja com interface de terminal implementada em Java, utilizando Java RMI para chamadas remotas e Apache ZooKeeper para compartilhamento de estado e coordenação distribuída.

### Requisitos

- Java JDK 21 (versão utilizada no desenvolvimento).
- Distribuição binária do Apache ZooKeeper 3.9.7, contendo `lib/`.
- Bash no Linux ou Prompt de Comando (CMD) no Windows.
- Python 3 é opcional e necessário apenas para o script de testes em Python.

Configure `ZK_HOME` com o caminho da distribuição extraída do ZooKeeper em cada terminal utilizado para executar a aplicação ou os testes.

Bash:

```bash
export ZK_HOME="/caminho/para/apache-zookeeper-bin"
```

Fish:

```fish
set -gx ZK_HOME "/caminho/para/apache-zookeeper-bin"
```

Windows CMD:

```bat
set "ZK_HOME=C:\caminho\para\apache-zookeeper-bin"
```

### Executando a aplicação

Execute cada comando a partir da raiz do repositório, em um terminal separado. O exemplo utiliza dois servidores da loja e uma barreira inicial de tamanho 2.

| Terminal | Linux | Windows CMD |
|---|---|---|
| ZooKeeper | `./zoo.sh` | `zoo.bat` |
| Servidor A | `./server.sh localhost:2181 1099 2` | `server.bat localhost:2181 1099 2` |
| Servidor B | `./server.sh localhost:2181 1100 2` | `server.bat localhost:2181 1100 2` |
| Cliente | `./client.sh localhost:2181` | `client.bat localhost:2181` |

Aguarde a inicialização do ZooKeeper antes de iniciar os servidores. Aguarde a indicação de que os servidores estão prontos antes de iniciar os clientes. Outros clientes podem ser iniciados com o mesmo comando. Os argumentos do servidor são `<zkAddress> <rmiPort> [barrierSize]`. Para uma demonstração com apenas um servidor, utilize uma barreira de tamanho 1. Todos os servidores de uma mesma execução do ZooKeeper devem utilizar o mesmo tamanho de barreira e portas RMI distintas.

Os scripts fornecidos destinam-se à demonstração local, em um único computador. O ZooKeeper utiliza um diretório temporário de dados; reiniciar seu script cria uma nova loja. Reiniciar apenas um servidor da loja, mantendo o ZooKeeper em execução, preserva o estado compartilhado.

### Comandos do cliente

| Comando | Descrição |
|---|---|
| `LIST` | Lista os produtos e o estoque disponível. |
| `GET <id>` | Exibe detalhes de um produto. |
| `CART` | Exibe o carrinho atual. |
| `ADD <id>` | Adiciona uma unidade ao carrinho. |
| `REMOVE <id>` | Remove uma unidade do carrinho. |
| `BUY` | Submete uma compra assíncrona. |
| `STATUS <orderId>` | Consulta se uma compra está pendente, concluída ou rejeitada. |
| `HELP` | Exibe os comandos disponíveis. |
| `EXIT` | Encerra o cliente. |

Exemplo: `LIST`, `ADD 001`, `ADD 002`, `CART`, `BUY` e, em seguida, `STATUS <orderId>`, utilizando o identificador retornado por `BUY`.

Se uma chamada RMI falhar, o cliente tenta se reconectar no próximo comando de compra ou consulta, preservando seu UUID. Consulte o carrinho antes de repetir `ADD` ou `REMOVE`, pois a chamada que falhou pode já ter alterado o carrinho. Quando `BUY` indicar que não foi possível confirmar a submissão, repita `BUY` para reutilizar o UUID da compra.

### Conceitos de sistemas distribuídos

| Conceito | Aplicação |
|---|---|
| Java RMI | Operações remotas da loja. |
| Barreira distribuída | Sincroniza a inicialização dos servidores. |
| Locks distribuídos | Protegem o carrinho (por cliente) e o estoque (por produto, disputado pelas vendas do líder e pelo `RESTOCK`; adquiridos em ordem crescente de id para evitar deadlock). |
| Fila FIFO persistente | Armazena as solicitações de compra pendentes. |
| Eleição de líder | Seleciona o único processador de compras e permite sua substituição em caso de falha. |
| Transações atômicas | Atualizam estoque, compra, carrinho e fila em conjunto. |
| Idempotência | Reutiliza identificadores persistentes de compras para evitar duplicações. |
| Descoberta de serviços | Registra servidores prontos por meio de znodes efêmeros. |
| Balanceamento de carga | Seleciona os servidores aleatoriamente ao conectar ou reconectar. |

O ZooKeeper fornece estado compartilhado e coordenação; os clientes realizam operações da loja por meio de RMI. Os registros de servidores que falharam desaparecem quando suas sessões com o ZooKeeper expiram.

### Testes automatizados

A partir da raiz do repositório, com `ZK_HOME` configurado, escolha um dos scripts:

```bash
python3 tests/run_tests.py
# ou, no Linux:
bash tests/run_tests.sh
```

No Windows CMD:

```bat
tests\run_tests.bat
```

Os scripts compilam a aplicação e iniciam processos temporários e isolados do ZooKeeper e dos servidores da loja. Não é necessário iniciar a aplicação manualmente. Os testes abrangem RMI, comandos do cliente, carrinhos, locks, barreiras, filas, compras, concorrência pelo estoque, substituição do líder, descoberta e persistência após a reinicialização dos servidores da loja.

### Console de administração

A reposição de estoque é um papel separado do comprador: o cliente usa a interface RMI `Shop` e o administrador usa `ShopAdmin` (cada servidor publica as duas no RMI Registry).

```bat
admin.bat localhost:2181
```

| Comando | Descrição |
|---|---|
| `LIST` | Lista produtos e estoque. |
| `RESTOCK <id> <n>` | Repõe `n` unidades do produto (usa o lock distribuído do produto). |
| `SERVERS` | Lista os servidores registrados no ZooKeeper. |
| `HELP` / `EXIT` | Ajuda / encerra. |

### Demonstração do lock distribuído

Antes de iniciar os servidores, ative um atraso de demonstração que mantém o lock de estoque por alguns segundos:

```bat
set CE_SHOP_DEMO_DELAY_MS=5000
server.bat localhost:2181 1099 2
```

(Linux: `CE_SHOP_DEMO_DELAY_MS=5000 ./server.sh localhost:2181 1099 2`.) Em um cliente, execute `ADD 002` e `BUY`; logo em seguida, no `admin.bat`, `RESTOCK 002 10`. O servidor que executa o `RESTOCK` exibe `[LOCK] Esperando ...` até o líder concluir a venda; depois a reposição é aplicada. Sem a variável, o atraso é zero.

### Demonstração de tolerância a falhas

Com dois servidores em execução, adicione produtos ao carrinho de um cliente. Encerre o servidor indicado na mensagem de conexão desse cliente. Execute `CART` para detectar a falha e execute `CART` novamente para reconectar. O carrinho deve continuar disponível. Caso o servidor encerrado seja o líder, observe os logs de eleição do servidor restante.
