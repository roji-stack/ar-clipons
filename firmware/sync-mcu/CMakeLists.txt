cmake_minimum_required(VERSION 3.13)

# Needs pico-sdk 1.5.1 with its tinyusb submodule:  cmake -B build -DPICO_SDK_PATH=/path/to/pico-sdk
set(PICO_BOARD seeed_xiao_rp2040)
if(NOT PICO_SDK_PATH)
    set(PICO_SDK_PATH $ENV{PICO_SDK_PATH})
endif()
include(${PICO_SDK_PATH}/external/pico_sdk_import.cmake)

project(sync_mcu C CXX ASM)
set(CMAKE_C_STANDARD 11)
pico_sdk_init()

add_executable(sync_mcu src/main.c src/lsm6dsox.c src/diagnose.c)
target_compile_options(sync_mcu PRIVATE -Wall -Wextra)
target_link_libraries(sync_mcu pico_stdlib hardware_spi)
# USB only: the UART would claim GPIO1, which is the IMU's chip select.
pico_enable_stdio_usb(sync_mcu 1)
pico_enable_stdio_uart(sync_mcu 0)
# Drop data rather than stall sampling if the host stops reading.
target_compile_definitions(sync_mcu PRIVATE PICO_STDIO_USB_STDOUT_TIMEOUT_US=2000)
pico_add_extra_outputs(sync_mcu)
