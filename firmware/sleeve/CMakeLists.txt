cmake_minimum_required(VERSION 3.16)
set(PROJECT_VER "0.3.0")
include($ENV{IDF_PATH}/tools/cmake/project.cmake)
# Only build what the sleeve uses.
idf_build_set_property(MINIMAL_BUILD ON)
project(buzzer_sleeve)
