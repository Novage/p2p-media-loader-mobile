// The test of our patch of usrsctp (native/cmake/usrsctp-timer.patch): its
// timer thread fires each timer in time, and sleeps while no timer is due. It
// calls usrsctp's internal timer functions. Fails with a message and a non-zero
// exit.

#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <time.h>
#include <usrsctp.h>

#ifdef __APPLE__
#include <mach/mach.h>
#endif

// The timer's type needs its TAILQ_ENTRY.
#include <user_queue.h>

#include <netinet/sctp_callout.h>

#include "check.h"

// How late a timer can be on a busy computer.
#define LATE_MS 1000
// More than each wait of the test.
#define NEVER_MS (20 * 1000)

static int64_t now_ms(void) {
  struct timespec time;
  clock_gettime(CLOCK_MONOTONIC, &time);
  return (int64_t)time.tv_sec * 1000 + time.tv_nsec / 1000000;
}

static void sleep_ms(long ms) {
  nanosleep(&(struct timespec){.tv_sec = ms / 1000, .tv_nsec = ms % 1000 * 1000000}, NULL);
}

// A timer, and when it fired; 0 before.
typedef struct {
  sctp_os_timer_t timer;
  uint32_t delay;
  int64_t start;
  atomic_llong fired;
  int repeats;
} test_timer;

static void start(test_timer *self, uint32_t delay);

static void on_timer(void *arg) {
  test_timer *self = arg;
  if (self->repeats > 0) {
    self->repeats--;
    start(self, self->delay);
  } else {
    atomic_store(&self->fired, now_ms());
  }
}

static void start(test_timer *self, uint32_t delay) {
  self->delay = delay;
  self->start = now_ms();
  sctp_os_timer_start(&self->timer, delay, on_timer, self);
}

static void check_fires(test_timer *self) {
  int64_t end = self->start + self->delay + LATE_MS;
  while (atomic_load(&self->fired) == 0 && now_ms() < end) {
    sleep_ms(1);
  }
  int64_t fired = atomic_load(&self->fired);
  CHECK(fired != 0);
  // 1: both times are cut to a whole ms.
  CHECK(fired - self->start >= (int64_t)self->delay - 1);
}

// How often the threads of the process went to sleep, or lost their core.
static long switches(void) {
#ifdef __APPLE__
  // getrusage gives 0 here.
  task_events_info_data_t events;
  mach_msg_type_number_t count = TASK_EVENTS_INFO_COUNT;
  CHECK(task_info(mach_task_self(), TASK_EVENTS_INFO, (task_info_t)&events, &count) ==
        KERN_SUCCESS);
  return events.csw;
#else
  struct rusage usage;
  CHECK(getrusage(RUSAGE_SELF, &usage) == 0);
  return usage.ru_nvcsw;
#endif
}

// The ticks stop while the device sleeps, as the thread's wait does. On a Mac that
// slept since its start, this fails with CLOCK_MONOTONIC.
static void test_clock(void) {
#ifdef __APPLE__
  uint32_t uptime = (uint32_t)(clock_gettime_nsec_np(CLOCK_UPTIME_RAW) / 1000000);
  CHECK(sctp_get_tick_count() - uptime < LATE_MS);
#endif
}

static void test_timers(void) {
  static test_timer never, stopped, late, early, again;
  test_timer *all[] = {&never, &stopped, &late, &early, &again};
  for (size_t i = 0; i < sizeof all / sizeof *all; i++) {
    memset(all[i], 0, sizeof *all[i]);
    sctp_os_timer_init(&all[i]->timer);
  }

  // The thread sleeps for the far timer, and an earlier one wakes it.
  start(&never, NEVER_MS);
  sleep_ms(50);
  start(&stopped, 100);
  start(&late, 200);
  start(&early, 30);
  CHECK(sctp_os_timer_stop(&stopped.timer) == 1);
  check_fires(&early);
  CHECK(atomic_load(&late.fired) == 0 || late.fired >= early.fired);
  check_fires(&late);

  // A timer that starts itself again, as a retransmission does.
  again.repeats = 5;
  start(&again, 5);
  sleep_ms(30);
  int64_t end = now_ms() + LATE_MS;
  while (atomic_load(&again.fired) == 0 && now_ms() < end) {
    sleep_ms(1);
  }
  CHECK(atomic_load(&again.fired) != 0);
  CHECK(atomic_load(&stopped.fired) == 0);

  // As released, the thread wakes 100 times a second.
  long before = switches();
  sleep_ms(1000);
  long count = switches() - before;
  fprintf(stderr, "sctp_timer_test: %ld context switches in an idle second\n", count);
  // The sleep of this thread is one: a counter that does not count is no proof.
  CHECK(count > 0 && count < 30);
  CHECK(sctp_os_timer_stop(&never.timer) == 1);
}

int main(void) {
  // The second time: the thread starts again after its end.
  for (int i = 0; i < 2; i++) {
    usrsctp_init(0, NULL, NULL);
    test_clock();
    test_timers();
    int64_t start_of_end = now_ms();
    while (usrsctp_finish() != 0) {
      sleep_ms(1);
    }
    // It does not wait for the thread's sleep.
    CHECK(now_ms() - start_of_end < LATE_MS);
  }
  return 0;
}
