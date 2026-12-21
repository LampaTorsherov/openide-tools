// Disposable D5 target. The Kotlin driver locates executable lines by their comments.
package main

import (
	"fmt"
	"os"
	"sync"
	"time"
)

var Watched int

func increment(n int) int {
	n++ // inside
	return n
}

// Keep the next software breakpoint away from the instruction immediately
// after the muted hardware write trap on amd64.
func checkMuted() {
	if Watched != 43 {
		panic("second write missing")
	}
}

func worker(ready, done chan bool) {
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
	x = increment(x) // call
	Watched = x      // write1
	Watched++        // write2
	checkMuted()
	Watched++            // write3
	Watched++            // write4
	fmt.Println(Watched) // finish
	close(done)
}
