CXX ?= g++
CXXFLAGS ?= -O2 -std=c++17 -Wall -Wextra -pthread
# Link system sqlite3; fall back to the versioned runtime lib when -dev is absent.
SQLITE_LIB := $(shell echo 'int main(){}' | $(CXX) -x c++ - -lsqlite3 -o /dev/null 2>/dev/null && echo -lsqlite3 || echo -l:libsqlite3.so.0)
LDLIBS := $(SQLITE_LIB) -lssl -lcrypto -pthread

SRC := src/util.cpp src/smart.cpp src/store.cpp src/net.cpp src/telegram.cpp src/http_server.cpp
OBJ := $(SRC:.cpp=.o)

all: serii-server

serii-server: src/main.o $(OBJ)
	$(CXX) $(CXXFLAGS) $^ -o $@ $(LDLIBS)

serii-tests: tests/test_main.o src/util.o src/smart.o src/store.o
	$(CXX) $(CXXFLAGS) $^ -o $@ $(LDLIBS)

%.o: %.cpp
	$(CXX) $(CXXFLAGS) -c $< -o $@

test: serii-tests
	./serii-tests

clean:
	rm -f $(OBJ) src/main.o tests/test_main.o serii-server serii-tests

.PHONY: all test clean
