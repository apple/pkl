/*
 * Copyright © 2026 Apple Inc. and the Pkl project authors. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// test_pkl.c
#include <stdio.h>
#include <stdlib.h>
#include <assert.h>
#include <string.h>
#include "pkl.h"

#if defined(__clang__)
// suppress clang errors around passing NULL into params annotated as non-null
// even though these are annotated as not nullable, our `pkl.c` methods still need to handle
// if it receives null because other C compilers don't have the concept of nullability, and will
// happily compile code that passes NULL into these argument positions.
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wnullability-extension"
#endif

// Callback for receiving messages
void test_message_handler(unsigned int length, const char *message,
		void *userData) {
	printf("Received message of length %d\n", length);
	// Store message in userData for verification
	if (userData != NULL) {
		char **stored = (char**) userData;
		*stored = malloc(length + 1);
		memcpy(*stored, message, length);
		(*stored)[length] = '\0';
	}
}

// Test pkl_version
void test_version(void) {
	const char *version = pkl_version();
	assert(version != NULL);
	printf("✓ pkl_version: %s\n", version);
}

// Test pkl_init and pkl_close
void test_init_close(void) {
	pkl_error_t err = { 0 };
	pkl_exec_t *exec = NULL;
	int result = pkl_init(test_message_handler, NULL, &exec, &err);
	assert(result == 0);
	assert(exec != NULL);

	result = pkl_close(exec, &err);
	assert(result == 0);
	printf("✓ pkl_init/close succeeded\n");
}

// Test error handling
void test_null_send_message(void) {
	pkl_error_t err = { 0 };
	int result = pkl_send_message(NULL, 0, NULL, &err);
	assert(result == -1);

	result = pkl_close(NULL, &err);
	assert(result == -1);
	printf("✓ Error handling works\n");
}

// A zero-length message decodes to nothing and must be reported as an error, not silently accepted.
void test_empty_message(void) {
	pkl_error_t err = { 0 };
	pkl_exec_t *exec = NULL;
	assert(pkl_init(test_message_handler, NULL, &exec, &err) == 0);

	char dummy = 0;
	int result = pkl_send_message(exec, 0, &dummy, &err);
	assert(result == PKL_ERR_PROTOCOL);

	assert(pkl_close(exec, &err) == 0);
	printf("✓ Empty message rejected\n");
}

void test_garbage_send_message(void) {
	pkl_error_t err = { 0 };
	pkl_exec_t *exec = NULL;
	assert(pkl_init(test_message_handler, NULL, &exec, &err) == 0);

	char *message = (char*) (unsigned char[] ) { 0x41, 0x42, 0x43 };
	int result = pkl_send_message(exec, 3, message, &err);
	assert(result == PKL_ERR_PROTOCOL);

	result = pkl_close(exec, &err);
	assert(result == 0);
	printf("✓ Garbage message becomes protocol exception\n");
}

int main(void) {
	printf("Running libpkl C tests...\n\n");

	test_version();
	test_init_close();
	test_null_send_message();
	test_empty_message();
	test_garbage_send_message();

	printf("\nAll tests passed!\n");
	return 0;
}

#if defined(__clang__)
#pragma clang diagnostic pop
#endif
