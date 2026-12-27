// The test of peer.c, with AddressSanitizer and UndefinedBehaviorSanitizer: a
// server of this process, and clients of this one and of another one.

#include "check.h"
#include "peer.h"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/wait.h>
#include <unistd.h>

static int new_server(uint16_t *port) {
  int server = socket(AF_INET, SOCK_STREAM, 0);
  CHECK(server >= 0);
  struct sockaddr_in address = {.sin_family = AF_INET};
  address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
  socklen_t length = sizeof(address);
  CHECK(bind(server, (struct sockaddr *)&address, length) == 0);
  CHECK(listen(server, 4) == 0);
  CHECK(getsockname(server, (struct sockaddr *)&address, &length) == 0);
  *port = ntohs(address.sin_port);
  return server;
}

static int connect_to(uint16_t port) {
  int client = socket(AF_INET, SOCK_STREAM, 0);
  CHECK(client >= 0);
  struct sockaddr_in address = {.sin_family = AF_INET, .sin_port = htons(port)};
  address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
  CHECK(connect(client, (struct sockaddr *)&address, sizeof(address)) == 0);
  return client;
}

// As Java connects: an IPv6 socket, to ::ffff:127.0.0.1.
static int connect_mapped_to(uint16_t port) {
  int client = socket(AF_INET6, SOCK_STREAM, 0);
  CHECK(client >= 0);
  int off = 0;
  CHECK(setsockopt(client, IPPROTO_IPV6, IPV6_V6ONLY, &off, sizeof(off)) == 0);
  struct sockaddr_in6 address = {.sin6_family = AF_INET6, .sin6_port = htons(port)};
  CHECK(inet_pton(AF_INET6, "::ffff:127.0.0.1", &address.sin6_addr) == 1);
  CHECK(connect(client, (struct sockaddr *)&address, sizeof(address)) == 0);
  return client;
}

// Takes the next connection, and gives its client's port.
static int accept_from(int server, uint16_t *client_port) {
  struct sockaddr_in address;
  socklen_t length = sizeof(address);
  int connection = accept(server, (struct sockaddr *)&address, &length);
  CHECK(connection >= 0);
  *client_port = ntohs(address.sin_port);
  return connection;
}

static void test_a_connection_of_this_process(int (*connect_client)(uint16_t)) {
  uint16_t port;
  uint16_t client_port;
  int server = new_server(&port);
  int client = connect_client(port);
  int connection = accept_from(server, &client_port);
  CHECK(p2pml_is_own_connection(port, client_port));
  // Another port of either end is another connection.
  CHECK(!p2pml_is_own_connection(port + 1, client_port));
  CHECK(!p2pml_is_own_connection(port, client_port + 1));
  close(client);
  CHECK(!p2pml_is_own_connection(port, client_port));
  close(connection);
  close(server);
}

static void test_a_connection_of_another_process(void) {
  uint16_t port;
  uint16_t client_port;
  int server = new_server(&port);
  pid_t child = fork();
  CHECK(child >= 0);
  if (child == 0) {
    int client = connect_to(port);
    char byte;
    // Open until the test closes its end.
    ssize_t count = read(client, &byte, 1);
    _exit(count == 0 ? 0 : 1);
  }
  int connection = accept_from(server, &client_port);
  CHECK(!p2pml_is_own_connection(port, client_port));
  close(connection);
  int status;
  CHECK(waitpid(child, &status, 0) == child);
  CHECK(status == 0);
  close(server);
}

int main(void) {
  test_a_connection_of_this_process(connect_to);
  test_a_connection_of_this_process(connect_mapped_to);
  test_a_connection_of_another_process();
  puts("peer tests passed");
  return 0;
}
