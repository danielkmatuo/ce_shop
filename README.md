# Necessary setup to start the server:

- ### Download Apache Zookeeper 3.9.7, if you haven't already it installed.
- ### Set an environment variable on your terminal, or CMD (Command Prompt) called `ZK_HOME`. On linux, do the following:
- `set -gx ZK_HOME "your/path/to/zookeeper/directory"`
- ### Then, run the following scripts:
- `./zoo.sh` to start and configure Zookeper
- `./server.sh localhost:2181 <SERVERPORT> <BARRIERSIZE>`, where `SERVERPORT = arbitrary port to start the server`.

- ### To set the environment variable on windows, do the following:
- `set "ZK_HOME=C:\path\to\apache-zookeeper-bin"`

# Connection to server:

- ### After setting up the server, you can connect using the `client` scripts. On linux, do the following:
- `./client localhost SERVERPORT`, where `SERVERPORT = same port used for the server initialization`.

# Testing the application:

### If you have python3 installed on your machine, you can do the following:
- On linux: `set -gx ZK_HOME "your/path/to/zookeeper/diretory"`
- `python3 tests/run_tests.py`

### Otherwise, do the following:
- On linux: `set -gx ZK_HOME "your/path/to/zookeeper/diretory"`
- `./tests/run_tests.sh`

---

# Preparação necessária para iniciar o servidor:

- ### Baixe o Apache Zookeeper 3.9.7, se ainda não tem instalado em sua máquina.
- ### Crie uma variável de ambiente em seu terminal ou CMD (Prompt de Comando) chamada `ZK_HOME`. No linux, faça o seguinte:
- `set -gx ZK_HOME "seu/caminho/para/pasta/zookeeper"`
- ### Em seguida, rode os seguintes scripts:
- `./zoo.sh` para configurara e inicializar o Zookeeper.
- `./server.sh localhost:2181 <SERVERPORT> <BARRIERSIZE>`, aonde `SERVERPORT = port arbitrario para inicializar o servidor`

# Conectando com o servidor:

- ### Depois de preparar o ambiente e inicializar o servidor, você pode se conectar utilizando os scripts `client`. No linux, faça o seguinte:
- `./client localhost SERVERPORT`, aonde `SERVERPORT = mesmo port utilizado na inicializacao do servidor`.
