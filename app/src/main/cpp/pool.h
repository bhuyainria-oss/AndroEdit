// Shares work between the processor's cores. The threads stay alive between jobs, and work is handed out in small pieces,
// so a slow core never holds up the fast ones. Several jobs can run at the same time.
#pragma once
#include <algorithm>
#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <functional>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>

namespace pool {

struct Job {
  const std::function<void(int)>* body;
  int count;
  std::atomic<int> next{0}, left;
  Job(const std::function<void(int)>* b, int n) : body(b), count(n), left(n) {}
};

class Pool {
 public:
  static Pool& get() { static Pool* p = new Pool; return *p; }  // never torn down, so nothing can outlive it
  int size() const { return int(threads_.size()) + 1; }
  void run(int count, const std::function<void(int)>& body) {
    if (count <= 0) return;
    if (count == 1 || threads_.empty()) { for (int i = 0; i < count; i++) body(i); return; }
    auto job = std::make_shared<Job>(&body, count);
    { std::lock_guard<std::mutex> l(m_); jobs_.push_back(job); }
    wake_.notify_all();
    work(*job);
    std::unique_lock<std::mutex> l(m_);
    done_.wait(l, [&] { return job->left.load() == 0; });
  }

 private:
  Pool() {
    int n = std::clamp(int(std::thread::hardware_concurrency()), 1, 8) - 1;
    for (int i = 0; i < n; i++) { threads_.emplace_back([this] { loop(); }); threads_.back().detach(); }
  }
  void work(Job& j) {
    for (int i; (i = j.next.fetch_add(1)) < j.count;) {
      (*j.body)(i);
      if (j.left.fetch_sub(1) == 1) { std::lock_guard<std::mutex> l(m_); done_.notify_all(); }
    }
  }
  void loop() {
    for (;;) {
      std::shared_ptr<Job> j;
      {
        std::unique_lock<std::mutex> l(m_);
        wake_.wait(l, [&] {
          while (!jobs_.empty() && jobs_.front()->next.load() >= jobs_.front()->count) jobs_.pop_front();
          return !jobs_.empty();
        });
        j = jobs_.front();
      }
      work(*j);
    }
  }
  std::vector<std::thread> threads_;
  std::deque<std::shared_ptr<Job>> jobs_;
  std::mutex m_;
  std::condition_variable wake_, done_;
};

// Runs body(from, to) over small pieces of the range, in no particular order.
inline void spread(int begin, int end, const std::function<void(int, int)>& body) {
  int n = end - begin; if (n <= 0) return;
  Pool& p = Pool::get();
  int pieces = std::min(n, p.size() == 1 ? 1 : p.size() * 4);
  p.run(pieces, [&](int i) { body(begin + int(int64_t(n) * i / pieces), begin + int(int64_t(n) * (i + 1) / pieces)); });
}

}  // namespace pool
