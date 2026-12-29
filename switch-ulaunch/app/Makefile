ifeq ($(strip $(DEVKITPRO)),)
$(error "Please set DEVKITPRO in your environment.")
endif

TOPDIR ?= $(CURDIR)
include $(DEVKITPRO)/libnx/switch_rules

TARGET      := cevlon-tv
BUILD       := build
SOURCES     := src ../common/src
INCLUDES    := include ../common/include
DATA        := data

APP_TITLE   := Cevlon TV
APP_AUTHOR  := FaserF
APP_VERSION ?= 1.0.0

ARCH        := -march=armv8-a+crc+crypto -mtune=cortex-a57 -mtp=soft -fPIE
CFLAGS      := -g -Wall -O2 -ffunction-sections $(ARCH) $(INCLUDE) -D__SWITCH__
CXXFLAGS    := $(CFLAGS) -std=gnu++17 -fno-exceptions
ASFLAGS     := -g $(ARCH)
LDFLAGS     = -specs=$(DEVKITPRO)/libnx/switch.specs -g $(ARCH) -Wl,-Map,$(notdir $*.map)

PKG_CONFIG  := $(shell command -v aarch64-none-elf-pkg-config || echo pkg-config)
ifeq ($(CEVLON_WITH_MPV),1)
CXXFLAGS    += -DCEVLON_WITH_MPV=1
PKG_DEPS    := mpv SDL2_image SDL2_ttf sdl2 libcurl
else
PKG_DEPS    := SDL2_image SDL2_ttf sdl2 libcurl
endif

STATIC_LIBS := $(shell PKG_CONFIG_LIBDIR=$(PORTLIBS)/lib/pkgconfig $(PKG_CONFIG) --static --libs $(PKG_DEPS) 2>/dev/null)
ifeq ($(strip $(STATIC_LIBS)),)
STATIC_LIBS := -lSDL2_image -lSDL2_ttf -lSDL2 -lpng -ljpeg -lfreetype -lcurl -lmbedtls -lmbedx509 -lmbedcrypto -lz
endif
LIBS        := -Wl,--start-group $(STATIC_LIBS) -lEGL -lglapi -ldrm_nouveau -lharfbuzz -lbz2 -lwebp -lm -lnx -Wl,--end-group
LIBDIRS     := $(PORTLIBS) $(LIBNX)

export LD   := $(CXX)

ifneq ($(BUILD),$(notdir $(CURDIR)))

export OUTPUT   := $(CURDIR)/$(TARGET)
export TOPDIR   := $(CURDIR)
export VPATH    := $(foreach dir,$(SOURCES),$(CURDIR)/$(dir))
export DEPSDIR  := $(CURDIR)/$(BUILD)

CPPFILES        := $(foreach dir,$(SOURCES),$(notdir $(wildcard $(dir)/*.cpp)))
export OFILES   := $(CPPFILES:.cpp=.o)
export INCLUDE  := $(foreach dir,$(INCLUDES),-I$(CURDIR)/$(dir)) $(foreach dir,$(LIBDIRS),-I$(dir)/include)
export LIBPATHS := $(foreach dir,$(LIBDIRS),-L$(dir)/lib)

.PHONY: $(BUILD) clean all

all: $(BUILD)

$(BUILD):
	@[ -d $@ ] || mkdir -p $@
	@$(MAKE) --no-print-directory -C $(BUILD) -f $(CURDIR)/Makefile

clean:
	@rm -fr $(BUILD) $(TARGET).nro $(TARGET).nacp $(TARGET).elf

else

DEPENDS := $(OFILES:.o=.d)

$(OUTPUT).nro: $(OUTPUT).elf $(OUTPUT).nacp
$(OUTPUT).elf: $(OFILES)

-include $(DEPENDS)

endif
