CC = arm-none-eabi-g++
CFLAGS = -Wall -O2 -march=armv8-a -mtune=cortex-a53
INCLUDES = -I include

TARGET = standalone_main
SRC = src/standalone_main.cpp
OBJ = $(SRC:.cpp=.o)

all: $(TARGET)

$(TARGET): $(OBJ)
	$(CC) $(CFLAGS) $(INCLUDES) -o $@ $^

%.o: %.cpp
	$(CC) $(CFLAGS) $(INCLUDES) -c -o $@ $<

src/standalone_main.cpp: scripts/build_nsp.sh

clean:
	rm -f $(TARGET) $(OBJ)

.PHONY: all clean