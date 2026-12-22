# 10 short questions, none used for calibration; answers checked by substring
Q=[("What is 23 + 19? Reply with only the number.","42"),("What is the capital of Japan? Reply with one word.","Tokyo"),("Thủ đô của Pháp là thành phố nào? Trả lời một từ.","Paris"),
("Translate to English: con mèo. Reply with only the translation.","cat"),("Which is larger, 91 or 19? Reply with only the number.","91"),
("Từ các tệp a.txt, b.png, c.txt, có bao nhiêu tệp .txt? Chỉ trả lời bằng số.","2"),("What colour is a ripe banana? One word.","ellow"),
("Return JSON with key \"app\" and value \"settings\". Only JSON.","\"settings\""),("What is 12 * 12? Reply with only the number.","144"),("Spell the word 'phone' backwards.","enohp")]
fmt=lambda q:"<|im_start|>user\n"+q+"<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
