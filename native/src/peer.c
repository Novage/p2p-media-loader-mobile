#include "peer.h"

#include <arpa/inet.h>
#include <dirent.h>
#include <netinet/in.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>

// The open files of this process, one entry for each.
#ifdef __linux__
#define OPEN_FILES "/proc/self/fd"
#else
#define OPEN_FILES "/dev/fd"
#endif

// 127.0.0.1 in an IPv6 socket: ::ffff:127.0.0.1.
static const uint8_t mapped_loopback[16] = {[10] = 0xff, [11] = 0xff, [12] = 127, [15] = 1};

typedef int (*name_function)(int, struct sockaddr *, socklen_t *);

// Whether `name_of` (getsockname or getpeername) gives `port` of 127.0.0.1.
static bool is_loopback_port(int file, name_function name_of, uint16_t port) {
  union {
    struct sockaddr_storage storage;
    struct sockaddr any;
    struct sockaddr_in ipv4;
    struct sockaddr_in6 ipv6;
  } name = {0};
  socklen_t length = sizeof(name);
  if (name_of(file, &name.any, &length) != 0) {
    return false;
  }
  switch (name.any.sa_family) {
  case AF_INET:
    return name.ipv4.sin_port == htons(port) && name.ipv4.sin_addr.s_addr == htonl(INADDR_LOOPBACK);
  case AF_INET6:
    return name.ipv6.sin6_port == htons(port) &&
           memcmp(name.ipv6.sin6_addr.s6_addr, mapped_loopback, sizeof(mapped_loopback)) == 0;
  default:
    return false;
  }
}

bool p2pml_is_own_connection(uint16_t server_port, uint16_t client_port) {
  DIR *files = opendir(OPEN_FILES);
  if (files == NULL) {
    return false;
  }
  bool own = false;
  const struct dirent *entry;
  // Each thread has a DIR of its own, which is all that readdir needs.
  // NOLINTNEXTLINE(concurrency-mt-unsafe)
  while (!own && (entry = readdir(files)) != NULL) {
    char *end = NULL;
    long file = strtol(entry->d_name, &end, 10);
    // "." and ".." are not numbers. A file that is not a socket has no name.
    own = end != entry->d_name && is_loopback_port((int)file, getsockname, client_port) &&
          is_loopback_port((int)file, getpeername, server_port);
  }
  closedir(files);
  return own;
}
