-- Hospital directory used for "nearest doctor" scheduling.
-- Moved out of source code (it was a hard-coded list in the Python backend) so it can be
-- maintained per region without a redeploy.
INSERT INTO hospitals (code, name, doctor_name, specialization, rating, user_ratings_total, address,
                       latitude, longitude, phone, website, ai_recommended, availability, experience, active)
VALUES
('hosp_saveetha', 'Saveetha Medical College & Hospital', 'Dr. S. Lakshmi, MD', 'Obstetrics & High-Risk Pregnancy',
 4.9, 412, 'Saveetha Nagar, Thandalam, Poonamallee High Road, Chennai, Tamil Nadu 602105',
 13.0286, 80.0164, '+91 44 2681 0594', 'https://saveethamedicalcollege.com', TRUE, 'Available Today', '18+ Years', TRUE),
('hosp_acs', 'ACS Medical College and Hospital', 'Dr. K. Geetha, MD', 'Obstetrics & Maternal Care',
 4.8, 210, 'Velappanchavadi, Poonamallee High Road, Chennai, Tamil Nadu 600077',
 13.0518, 80.1252, '+91 44 2680 1580', 'https://www.acsmch.ac.in', TRUE, 'Available Today', '15+ Years', TRUE),
('hosp_sri_ramachandra', 'Sri Ramachandra Medical Centre', 'Dr. J. Radhika, MD, DGO', 'Senior Obstetric Consultant',
 4.9, 620, 'No. 1, Ramachandra Nagar, Porur, Chennai, Tamil Nadu 600116',
 13.0374, 80.1430, '+91 44 4592 8500', 'https://www.sriramachandra.edu.in', TRUE, 'Tomorrow', '22+ Years', TRUE),
('hosp_miot', 'MIOT International Hospital', 'Dr. P. Sundari, MD', 'Senior Obstetric Specialist',
 4.8, 480, '4/112, Mount Poonamallee Road, Manapakkam, Chennai, Tamil Nadu 600089',
 13.0234, 80.1834, '+91 44 4200 2288', 'https://www.miotinternational.com', FALSE, 'Available Today', '16+ Years', TRUE),
('hosp_apollo_cradle', 'Apollo Cradle & Children''s Hospital', 'Dr. Anitha Mohan, MD', 'Maternal-Fetal Medicine Specialist',
 4.8, 348, 'No. 2, Shafee Mohammed Road, Thousand Lights, Chennai, Tamil Nadu 600006',
 13.0601, 80.2520, '+91 44 2829 0200', 'https://www.apollocradle.com', FALSE, 'Available Now', '19+ Years', TRUE),
('hosp_mgm', 'MGM Healthcare', 'Dr. K. Deepa, MD', 'High-Risk Pregnancy Specialist',
 4.8, 215, 'No. 72, Nelson Manickam Road, Aminjikarai, Chennai, Tamil Nadu 600029',
 13.0732, 80.2201, '+91 44 4524 2424', 'https://mgmhealthcare.in', FALSE, 'Available Today', '14+ Years', TRUE);
