// Disposable D5 target. The Kotlin driver locates executable lines by their comments.
package main

import (
	"context"
	"fmt"
	"os"
	"runtime/pprof"
	"sync"
	"time"
)

var Watched int

func increment(n int) int {
	n++ // inside
	return n
}

// Delve single-steps the instruction at a software breakpoint on resume.
// Keep every watched store in a separate frame from the line breakpoints.
//
//go:noinline
func store(value int) {
	Watched = value
}

// Keep the next software breakpoint away from the instruction immediately
// after the muted hardware write trap on amd64.
func checkMuted() {
	if Watched != 43 {
		panic("second write missing")
	}
}

func worker(ready, done chan bool) {
	pprof.SetGoroutineLabels(pprof.WithLabels(context.Background(), pprof.Labels("b8", "B8-worker")))
	ready <- true
	<-done
}

func main() {
	switch os.Args[1] {
	case "panic":
		panic("D5 panic")
	case "fatal":
		var m sync.Mutex
		m.Unlock()
	case "hold":
		fmt.Println("D5 ready")
		time.Sleep(60 * time.Second)
		return
	}
	ready, done := make(chan bool), make(chan bool)
	go worker(ready, done)
	<-ready
	x := 41
	x = increment(x)   // call
	store(x)           // write1
	store(Watched + 1) // write2
	checkMuted()
	store(Watched + 1)   // write3
	store(Watched + 1)   // write4
	fmt.Println(Watched) // finish
	close(done)
}
